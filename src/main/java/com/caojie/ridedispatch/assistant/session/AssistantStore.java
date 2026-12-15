package com.caojie.ridedispatch.assistant.session;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.util.Optional;

// 会话和确认卡都存 Redis：重启不丢、多实例共享，过期自动消失
@Component
public class AssistantStore {

    // 会话：每说一句话重新计时，聊着的不会过期，走开半小时自动清掉
    static final Duration SESSION_TTL = Duration.ofMinutes(30);
    // 确认卡：不续期。卡上的价格和附近司机是生成那一刻的，过了就要重新报价
    public static final Duration CARD_TTL = Duration.ofMinutes(5);

    private static final String SESSION_KEY = "assistant:session:";
    private static final String CARD_KEY = "assistant:card:";

    private final StringRedisTemplate redis;
    private final JsonMapper json;

    public AssistantStore(StringRedisTemplate redis, JsonMapper json) {
        this.redis = redis;
        this.json = json;
    }

    public Session loadSession(long passengerId) {
        String s = redis.opsForValue().get(SESSION_KEY + passengerId);
        return s == null ? Session.empty() : json.readValue(s, Session.class);
    }

    public void saveSession(long passengerId, Session session) {
        redis.opsForValue().set(SESSION_KEY + passengerId, json.writeValueAsString(session), SESSION_TTL);
    }

    public void clearSession(long passengerId) {
        redis.delete(SESSION_KEY + passengerId);
    }

    public void saveCard(ConfirmCard card) {
        redis.opsForValue().set(CARD_KEY + card.id(), json.writeValueAsString(card), CARD_TTL);
    }

    public Optional<ConfirmCard> loadCard(String cardId) {
        String s = redis.opsForValue().get(CARD_KEY + cardId);
        return Optional.ofNullable(s).map(v -> json.readValue(v, ConfirmCard.class));
    }
}
