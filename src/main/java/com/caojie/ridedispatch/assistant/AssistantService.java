package com.caojie.ridedispatch.assistant;

import com.caojie.ridedispatch.assistant.agent.ReActAgent;
import com.caojie.ridedispatch.assistant.amap.Place;
import com.caojie.ridedispatch.assistant.fare.FareEstimator;
import com.caojie.ridedispatch.assistant.fare.NearbyDrivers;
import com.caojie.ridedispatch.assistant.intent.Intent;
import com.caojie.ridedispatch.assistant.intent.IntentContext;
import com.caojie.ridedispatch.assistant.intent.IntentExtractor;
import com.caojie.ridedispatch.assistant.intent.RideIntent;
import com.caojie.ridedispatch.assistant.place.PersonalPlace;
import com.caojie.ridedispatch.assistant.place.PlaceResolver;
import com.caojie.ridedispatch.assistant.place.Resolution;
import com.caojie.ridedispatch.assistant.place.Resolution.NeedChoice;
import com.caojie.ridedispatch.assistant.place.Resolution.NotFound;
import com.caojie.ridedispatch.assistant.place.Resolution.Resolved;
import com.caojie.ridedispatch.assistant.place.SelfLocation;
import com.caojie.ridedispatch.assistant.rule.RuleBook;
import com.caojie.ridedispatch.assistant.rule.RulePassage;
import com.caojie.ridedispatch.assistant.session.AssistantStore;
import com.caojie.ridedispatch.assistant.session.ConfirmCard;
import com.caojie.ridedispatch.assistant.session.Session;
import com.caojie.ridedispatch.assistant.session.Slot;
import com.caojie.ridedispatch.assistant.trace.TraceOutcome;
import com.caojie.ridedispatch.assistant.trace.TraceRecorder;
import com.caojie.ridedispatch.assistant.trace.TurnTrace;
import com.caojie.ridedispatch.assistant.trip.CancelQuote;
import com.caojie.ridedispatch.assistant.trip.TripProgress;
import com.caojie.ridedispatch.assistant.trip.TripQuery;
import com.caojie.ridedispatch.assistant.trip.TripReplies;
import com.caojie.ridedispatch.common.BizException;
import com.caojie.ridedispatch.common.ErrorCode;
import com.caojie.ridedispatch.config.RideDispatchProperties;
import com.caojie.ridedispatch.dto.CreateOrderRequest;
import com.caojie.ridedispatch.entity.RideOrder;
import com.caojie.ridedispatch.enums.ServiceType;
import com.caojie.ridedispatch.service.OrderService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

// 对话的总流程，按后果分两条路：
// 叫车、取消有后果，走固定流程：模型只负责"听懂一句话"，查地点、估价、出卡的顺序全部由这里的代码决定。
// 只问不办的，交给受限的 ReAct 去查、去答；它没答出来，退回固定流程的答案。
// 这样分的依据是对比实验（BENCHMARK 第十四节）：提问类问题答全率 78% 对 53%
@Slf4j
@Service
public class AssistantService {

    private final IntentExtractor intentExtractor;
    private final PlaceResolver placeResolver;
    private final FareEstimator fareEstimator;
    private final NearbyDrivers nearbyDrivers;
    private final AssistantStore store;
    private final OrderService orderService;
    private final RideDispatchProperties properties;
    private final TraceRecorder traceRecorder;
    private final TripQuery tripQuery;
    private final RuleBook ruleBook;
    private final ReActAgent reActAgent;

    public AssistantService(IntentExtractor intentExtractor, PlaceResolver placeResolver,
                            FareEstimator fareEstimator, NearbyDrivers nearbyDrivers,
                            AssistantStore store, OrderService orderService, RideDispatchProperties properties,
                            TraceRecorder traceRecorder, TripQuery tripQuery, RuleBook ruleBook,
                            ReActAgent reActAgent) {
        this.intentExtractor = intentExtractor;
        this.placeResolver = placeResolver;
        this.fareEstimator = fareEstimator;
        this.nearbyDrivers = nearbyDrivers;
        this.store = store;
        this.orderService = orderService;
        this.properties = properties;
        this.traceRecorder = traceRecorder;
        this.tripQuery = tripQuery;
        this.ruleBook = ruleBook;
        this.reActAgent = reActAgent;
    }

    // 一步处理的结果：新的会话状态 + 要回给乘客的话 + 这是哪种结局。
    // next 表示没什么要问的，继续往下推进；reply 必须同时给出结局，trace 里才不会出现空的 outcome
    private record Step(Session session, AssistantReply reply, TraceOutcome outcome) {
        static Step next(Session s) { return new Step(s, null, null); }
        static Step reply(Session s, AssistantReply r, TraceOutcome o) { return new Step(s, r, o); }
    }

    // 原来的方法保留，给普通接口和测试用
    public AssistantReply chat(long passengerId, String text, Integer choiceIndex) {
        return chat(passengerId, text, choiceIndex, ChatProgress.NONE);
    }

    // 外层只管记录：建一轮的 trace、出错时记下错误码、最后交给 TraceRecorder。业务流程在 handle 里
    public AssistantReply chat(long passengerId, String text, Integer choiceIndex, ChatProgress progress) {
        TurnTrace trace = new TurnTrace(passengerId, text, choiceIndex);

        try {
            return handle(passengerId, text, choiceIndex, progress, trace);
        } catch (BizException e) {
            trace.fail(e.getErrorCode().getCode());
            throw e;
        } catch (RuntimeException e) {
            trace.fail(ErrorCode.SYSTEM_ERROR.getCode());
            throw e;
        } finally {
            traceRecorder.record(trace);   // 成功和失败都记：出错的那些轮最需要回放
        }
    }

    private AssistantReply handle(long passengerId, String text, Integer choiceIndex,
                                  ChatProgress progress, TurnTrace trace) {
        Session session = store.loadSession(passengerId);
        trace.session(session.id());

        Step step;
        AssistantReply answer = null;   // 又问又办时，问题的答案先放这里，最后拼到回复前面
        if (choiceIndex != null && session.choosingFor() != null) {
            step = choose(session, choiceIndex);
        } else if (text == null || text.isBlank()) {
            step = session.choosingFor() != null
                    ? repromptChoices(session)
                    : Step.reply(session, AssistantReply.text("告诉我从哪里出发、要去哪里吧。"), TraceOutcome.REPROMPT);
        } else {
            RideIntent intent = understand(session, text, progress, trace);
            if (session.choosingFor() != null && intent.choice() != null) {
                // 打字选候选（"地铁站那个"）：模型给出了序号，和点按钮走同一条路
                step = choose(session, intent.choice());
            } else if (intent.has(Intent.CANCEL) || intent.has(Intent.CALL_RIDE)) {
                answer = answers(passengerId, intent, text);
                step = act(passengerId, session, intent, progress, trace);
            } else {
                step = answerOnly(passengerId, session, intent, text, progress, trace);
            }
        }
        if (step.reply() == null) {
            step = resumePendingTo(step.session(), progress, trace);
        }
        if (step.reply() == null) {
            step = advance(passengerId, step.session(), progress);
        }

        AssistantReply reply = answer == null ? step.reply() : step.reply().after(answer);
        store.saveSession(passengerId, step.session());
        trace.finish(step.outcome(), reply);
        return reply;
    }

    // 第一句里提到的终点，起点定了之后接着处理，不再问乘客一遍
    private Step resumePendingTo(Session s, ChatProgress progress, TurnTrace trace) {
        // 不看 s.to() 有没有值：记下来的是他最近一次说的终点，比已经定好的那个新
        // （已经要去望京，又说"从万达广场去国贸"，选完是哪个万达，终点要换成国贸）
        if (s.pendingTo() == null) {
            return Step.next(s);
        }
        return fill(s.forgetPendingTo(), Slot.TO, s.pendingTo(), progress, trace);
    }

    // 乘客点了第几个候选
    private Step choose(Session s, int index) {
        if (index < 0 || index >= s.choices().size()) {
            return repromptChoices(s);
        }
        Place picked = s.choices().get(index);
        return Step.next(s.choosingFor() == Slot.FROM ? s.withFrom(picked) : s.withTo(picked));
    }

    private static Step repromptChoices(Session s) {
        return Step.reply(s, AssistantReply.choices("请从这几个里选一个：", s.choices()), TraceOutcome.REPROMPT);
    }

    // 调一次模型，把这句话变成意图。整轮对话只有这里用到模型
    private RideIntent understand(Session s, String text, ChatProgress progress, TurnTrace trace) {
        progress.stage("正在理解你的话……");
        IntentExtractor.Extraction extraction = intentExtractor.extract(text, s);
        trace.model(extraction);
        // 模型可能什么都没给（比如被带偏后只回了 null）：当作没有意图，走"和叫车无关"
        return extraction.intent() != null ? extraction.intent()
                : new RideIntent(List.of(), null, null, false, null, null);
    }

    // ---------- 问的：只读，按乘客问的先后逐个回答 ----------
    private AssistantReply answers(long passengerId, RideIntent intent, String text) {
        List<String> lines = new ArrayList<>();
        List<RulePassage> sources = new ArrayList<>();
        TripProgress trip = null;
        for (Intent i : intent.intents()) {
            switch (i) {
                case ASK_PROGRESS -> {
                    trip = tripQuery.progress(passengerId).orElse(null);
                    lines.add(trip != null ? TripReplies.progress(trip) : "你现在没有进行中的订单。");
                }
                case ASK_CANCEL_FEE -> {
                    // 同时要取消的话，取消卡上已经写了费用，不重复说
                    if (!intent.has(Intent.CANCEL)) lines.add(cancelFee(passengerId, sources));
                }
                case ASK_RULE -> lines.add(rule(intent.ruleQuestion() == null ? text : intent.ruleQuestion(), sources));
                case CALL_RIDE, CANCEL, OTHER -> { }   // 不是问题
            }
        }
        return lines.isEmpty() ? null : AssistantReply.answer(String.join("\n", lines), trip, sources);
    }

    // 只问不办：交给 ReAct。会话不变（叫车叫到一半问一句，回来接着叫）
    private Step answerOnly(long passengerId, Session s, RideIntent intent, String text,
                            ChatProgress progress, TurnTrace trace) {
        // ReAct 没答出来时用固定流程的答案。用到才算：查一次规则要 400 毫秒、调两次百炼，
        // 每次都先备好的话，大多数时候是白等、白花钱
        Supplier<AssistantReply> fallback = () -> answers(passengerId, intent, text);
        boolean asksSomething = intent.has(Intent.ASK_PROGRESS) || intent.has(Intent.ASK_CANCEL_FEE)
                || intent.has(Intent.ASK_RULE);
        if (!asksSomething) {
            if (s.choosingFor() != null) return repromptChoices(s);
            Optional<TripProgress> trip = tripQuery.progress(passengerId);
            if (trip.isEmpty()) return offTopic(s);
            // 模型说和叫车无关，但乘客手上有单：多半还是在说这一单（"车是什么颜色的，我下楼找找"），
            // 别一句话打发，继续往下查；查不出来就把这一单的情况告诉他
            fallback = () -> AssistantReply.progress(
                    "我只能帮忙叫车相关的事。你这一单：" + TripReplies.progress(trip.get()), trip.get());
        } else if (s.cardId() != null && intent.intents().equals(List.of(Intent.ASK_PROGRESS))
                && tripQuery.progress(passengerId).isEmpty()) {
            // 卡出了、还没下单，这时问"现在有车了吗"，问的只能是这一趟：重新算附近司机，出一张新卡
            return Step.next(s);
        }
        progress.stage("正在帮你查……");
        AssistantReply reply = askAgent(passengerId, intent, text, trace);
        return reply != null ? Step.reply(s, reply, TraceOutcome.ANSWERED)
                : Step.reply(s, fallback.get(), TraceOutcome.FALLBACK);
    }


    // 没有订单，话又和叫车对不上：看他叫车进行到哪一步，接着那一步说，别让他觉得前面白说了
    private static Step offTopic(Session s) {
        if (s.asking() != null) {
            return Step.reply(s, AssistantReply.text("我只能帮忙叫车相关的事。"
                    + (s.asking() == Slot.FROM ? "从哪里出发？" : "要去哪里？")), TraceOutcome.REPROMPT);
        }
        if (s.cardId() != null) return Step.next(s);   // 卡已经出了：再出一次，见 advance
        return Step.reply(s, AssistantReply.text("我是叫车助手，只能帮你叫车哦。告诉我从哪里到哪里吧。"),
                TraceOutcome.NOT_SUPPORTED);
    }

    // 没答出来就返回 null，不抛异常：话已经听懂了，答案也备好了，不该让乘客看到"助手有点忙"
    private AssistantReply askAgent(long passengerId, RideIntent intent, String text, TurnTrace trace)  {
        try {
            long left = ReActAgent.TIME_BUDGET_MS - TurnTrace.msSince(trace.getStartNanos());
            String ruleQuestion = !intent.has(Intent.ASK_RULE) ? null
                    : intent.ruleQuestion() == null ? text : intent.ruleQuestion();
            ReActAgent.Answer a = reActAgent.answer(passengerId, text, ruleQuestion, left);
            trace.agent(a);
            if (a.degraded()) return null;
            // 它查过进度，就把进度数据也带上，前端能画进度卡
            TripProgress trip = a.used("get_trip_progress") ? tripQuery.progress(passengerId).orElse(null) : null;
            return AssistantReply.answer(a.text(), trip, a.sources());
        } catch (RuntimeException e) {
            // 繁忙、熔断、名额用完，或者代码有 bug：都退回备好的答案，原因留在日志里
            log.warn("ReAct 出错，退回固定流程的答案 passengerId={}", passengerId, e);
            return null;
        }
    }

    private String cancelFee(long passengerId, List<RulePassage> sources) {
        return tripQuery.cancelQuote(passengerId)
                .map(q -> TripReplies.cancelFee(q, properties))
                .orElseGet(() -> rule("取消订单怎么收费", sources));
    }

    // 直接给规则原文，不让模型转述：转述可能把数字说错。
    // 只给最相关的一条：三条全给，一屏都是字，乘客反而找不到答案
    private String rule(String question, List<RulePassage> sources) {
        List<RulePassage> found = ruleBook.search(question);
        if (found.isEmpty()) return "这条规则我没有查到，不敢乱说。";
        RulePassage best = found.getFirst();
        if (!sources.contains(best)) sources.add(best);
        return best.text();
    }

    // ---------- 办的：取消、叫车 ----------

    private Step act(long passengerId, Session s, RideIntent intent, ChatProgress progress, TurnTrace trace) {
        if (intent.has(Intent.CANCEL)) {
            Optional<CancelQuote> quote = tripQuery.cancelQuote(passengerId);
            if (quote.isPresent()) {
                return cancelCard(s, quote.get(), intent.has(Intent.CALL_RIDE));
            }
            if (!intent.has(Intent.CALL_RIDE)) {
                // 没有订单，说的就是"这次不叫了"：清空会话，之前出的确认卡也跟着失效
                return Step.reply(Session.empty(), AssistantReply.text(
                        "好的，先不叫了。你现在没有进行中的订单，需要时再叫我。"), TraceOutcome.NO_ORDER);
            }
            // 没有订单、又说了要去哪（"不去国贸了，去望京"）：没东西可取消，按叫车处理
        }
        return ride(s, intent, progress, trace);
    }

    // 只出取消卡，不取消：真正取消要乘客点按钮，走 POST /orders/{id}/cancel
    private Step cancelCard(Session s, CancelQuote q, boolean alsoRide) {
        String text = TripReplies.cancel(q, properties);
        // 不能取消时只回一句话，不给按钮
        if (!q.allowed()) return Step.reply(s, AssistantReply.text(text), TraceOutcome.CANCEL_CARD);
        // "取消吧，重新叫一辆去望京"：一个乘客同时只能有一单，先取消，后半句也要有交代
        if (alsoRide) text += "取消后再告诉我新的行程。";
        return Step.reply(s, AssistantReply.cancel(text, q), TraceOutcome.CANCEL_CARD);
    }

    private Step ride(Session s, RideIntent intent, ChatProgress progress, TurnTrace trace) {
        if (intent.departLater()) {
            return Step.reply(s, AssistantReply.text("目前只支持现在出发，暂不支持预约。"), TraceOutcome.DEPART_LATER);
        }
        // 模型填的地点先过两道代码检查，不合格的当作没说：
        // "我这里""公司"这类搜不了的；把已经定好的地点原样抄回来的
        String from = changed(searchable(intent.from()), s.from());
        String to = changed(searchable(intent.to()), s.to());
        boolean fromPersonal = PersonalPlace.matches(intent.from());
        boolean toPersonal = PersonalPlace.matches(intent.to());

        // 正在选候选，这句话既没选、也没说新地点（只有两个候选却说"第五个"）：把候选再列一遍。
        // 往下走会变成问"从哪里出发？"，候选就丢了
        if (s.choosingFor() != null && from == null && to == null && !fromPersonal && !toPersonal) {
            return repromptChoices(s);
        }
        if (fromPersonal) {
            Session next = s.asking(Slot.FROM);
            return Step.reply(to == null ? next : next.rememberTo(to),
                    AssistantReply.text(unknownPlace(intent.from())), TraceOutcome.ASK_FROM);
        }
        if (from != null) {
            Step st = fill(s, Slot.FROM, from, progress, trace);
            if (st.reply() != null) {
                // 起点还要问，先把这句里的终点记下来，起点定了再接着处理
                return to == null ? st
                        : Step.reply(st.session().rememberTo(to), st.reply(), st.outcome());
            }
            s = st.session();
        }
        if (to != null) {
            Step st = fill(s, Slot.TO, to, progress, trace);
            if (st.reply() != null) return st;
            s = st.session();
        } else if (toPersonal) {
            return Step.reply(s.asking(Slot.TO), AssistantReply.text(unknownPlace(intent.to())), TraceOutcome.ASK_TO);
        }
        return Step.next(s);
    }

    // 只反问"要去哪里？"的话，乘客会觉得"我不是说了回家吗"：要说清楚为什么还得再说一遍
    private static String unknownPlace(String words) {
        return "你说的“" + words + "”，我不知道具体在哪，我这里没有存你的常用地址。告诉我小区名、楼名或附近的地标吧。";
    }

    // 模型偶尔把对话状态里已经定好的地点原样抄回来（乘客其实只说了"确认"）：当作没说。
    // 拿"王府井步行街（东城区）"再去搜一次，可能搜出别的候选，又让他选一遍
    private static String changed(String words, Place current) {
        boolean same = words != null && current != null
                && (words.equals(current.name()) || words.equals(IntentContext.describe(current)));
        return same ? null : words;
    }

    // 能不能拿去高德搜："我这里"（自己所在的位置）和"家、公司"（系统没存地址）都不行，返回 null 当作没说
    private static String searchable(String words) {
        return SelfLocation.matches(words) || PersonalPlace.matches(words) ? null : words;
    }

    // 把乘客说的一个地名变成确定的地点；sealed 让三种结局都必须处理
    private Step fill(Session s, Slot slot, String words, ChatProgress progress, TurnTrace trace) {
        progress.stage("正在查找“" + words + "”……");
        long t0 = System.nanoTime();
        Resolution resolution = placeResolver.resolve(words);
        trace.addMapMs(TurnTrace.msSince(t0));

        return switch (resolution) {
            case Resolved r -> Step.next(slot == Slot.FROM ? s.withFrom(r.place()) : s.withTo(r.place()));
            case NeedChoice c -> Step.reply(s.askChoice(slot, c.choices()),
                    AssistantReply.choices("你说的“" + words + "”是哪一个？", c.choices()), TraceOutcome.NEED_CHOICE);
            case NotFound n -> Step.reply(s, AssistantReply.text("没找到“" + words + "”，换个说法试试？"),
                    TraceOutcome.NOT_FOUND);
        };
    }

    // 缺什么问什么；起点终点都有了就生成确认卡
    private Step advance(long passengerId, Session s, ChatProgress progress) {
        if (s.from() == null) {
            return Step.reply(s.asking(Slot.FROM), AssistantReply.text("从哪里出发？"), TraceOutcome.ASK_FROM);
        }
        if (s.to() == null) {
            return Step.reply(s.asking(Slot.TO), AssistantReply.text("要去哪里？"), TraceOutcome.ASK_TO);
        }
        ConfirmCard card = buildCard(passengerId, s);
        store.saveCard(card);
        // 地点一改，旧卡号就清掉了（Session.withFrom / withTo）。还在，说明行程没变：乘客在打字说"确认"，
        // 或者问现在有没有车。司机数和有效期都重新算，出一张新卡，旧卡作废。
        // 打字永远不下单：听错一句话就会真的叫来一辆车，所以必须点按钮
        String text = s.cardId() == null ? cardText(card, properties) : sameTripText(card, properties);
        return Step.reply(s.withCard(card.id()), AssistantReply.card(text, card), TraceOutcome.CARD);
    }

    static String cardText(ConfirmCard card, RideDispatchProperties p) {
        return (card.nearbyCount() > 0 ? "" : noDriverText(p)) + "确认一下行程：";
    }

    static String sameTripText(ConfirmCard card, RideDispatchProperties p) {
        String lead = "行程没变。要叫车请点“确认叫车”，想换地方直接说“改成去……”。";
        if (card.nearbyCount() == 0) return lead + noDriverText(p);
        String count = card.nearbyCount() >= NearbyDrivers.COUNT_LIMIT
                ? NearbyDrivers.COUNT_LIMIT + " 位以上" : card.nearbyCount() + " 位";
        return lead + "附近现在有 " + count + "空闲司机，最近的约 " + card.nearestMeters() + " 米。";
    }

    // 附近没车时，下单前就说清楚：能不能下单、范围多大、等不到会怎样、等的时候能不能反悔。
    // 先说"可以下单"：先说没有司机的话，读起来像此路不通。
    // 数字和派单规则读同一份配置；"不收费"已核对 systemCancel 和 quoteCancelFee
    private static String noDriverText(RideDispatchProperties p) {
        return "可以下单，我会接着帮你找车。附近 " + plain(p.dispatchRadiusKm()) + " 公里内暂时没有空闲司机，可能要等一会儿；"
                + "等待中随时可以取消，不收费。" + p.dispatchGiveUpMinutes() + " 分钟内还派不出去，"
                + "订单会自动取消，同样不收费。";
    }

    // 3.0 → "3"，2.5 → "2.5"：给乘客看的数字不要带多余的 .0
    private static String plain(double v) {
        return BigDecimal.valueOf(v).stripTrailingZeros().toPlainString();
    }

    private ConfirmCard buildCard(long passengerId, Session s) {
        ServiceType type = ServiceType.EXPRESS;   // D2 先只做快车
        FareEstimator.Estimate est = fareEstimator.estimate(s.from(), s.to(), type);
        NearbyDrivers.Supply supply = nearbyDrivers.around(s.from(), type);
        return new ConfirmCard(UUID.randomUUID().toString(), passengerId, s.from(), s.to(), type,
                est.km(), est.fee(), supply.count(), supply.nearestMeters(),
                Instant.now().plus(AssistantStore.CARD_TTL));
    }

    // 乘客点了确认：用卡里存好的数据下单，不再经过模型
    public RideOrder confirm(long passengerId, String cardId) {
        // 幂等：这张卡已经下过单（连点、超时重试），直接返回那一单。必须放在所有检查之前：
        // 第一次确认后会话已经清空、卡也可能过期了，后面的检查都会把重试挡掉
        RideOrder existing = orderService.findByRequestId(passengerId, cardId);
        if (existing != null) {
            return existing;
        }

        // 只认会话里最新的那张卡：乘客改过终点后会生成新卡，旧卡在 Redis 里还没过期，
        // 不拦的话点旧卡就会按旧终点下单
        if (!cardId.equals(store.loadSession(passengerId).cardId())) {
            throw new BizException(ErrorCode.CARD_NOT_FOUND);
        }
        ConfirmCard card = store.loadCard(cardId)
                // 别人的卡当作不存在：不告诉对方"这张卡存在，只是不属于你"
                .filter(c -> c.passengerId() == passengerId)
                .orElseThrow(() -> new BizException(ErrorCode.CARD_NOT_FOUND));

        CreateOrderRequest req = new CreateOrderRequest(card.serviceType(),
                BigDecimal.valueOf(card.from().lng()), BigDecimal.valueOf(card.from().lat()), card.from().name(),
                BigDecimal.valueOf(card.to().lng()), BigDecimal.valueOf(card.to().lat()), card.to().name());
        RideOrder order = orderService.create(passengerId, req, card.fee(), cardId);

        traceRecorder.markOrdered(passengerId, cardId);

        store.clearSession(passengerId);   // 行程开始，下一次对话从头来
        return order;
    }
}