package com.caojie.ridedispatch.assistant.rule;

import com.caojie.ridedispatch.assistant.fare.FareProperties;
import com.caojie.ridedispatch.config.RideDispatchProperties;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

// 启动时把规则文档读进来、填好数字、切成小块。之后不再变，所有检索方式用的都是同一批小块
@Component
public class RuleLibrary {

    private final List<RuleChunk> chunks;

    public RuleLibrary(RideDispatchProperties properties, FareProperties fare) throws IOException {
        RuleNumbers numbers = new RuleNumbers(properties, fare);
        List<RuleChunk> all = new ArrayList<>();
        for (Resource file : filesInOrder("classpath:rules/*.md")) {
            all.addAll(split(numbers.fill(file.getContentAsString(StandardCharsets.UTF_8))));
        }
        requireUnique(all);
        chunks = List.copyOf(all);
    }

    public List<RuleChunk> chunks() {
        return chunks;
    }

    // 按小标题（## ）切，不按固定字数切：规则本来就是一节讲一件事。
    // 固定 200 字切一刀，可能把"3 分钟内免费"和"满 3 分钟收 5 元"切到两块里，只查到一半就会答错
    static List<RuleChunk> split(String markdown) {
        String[] parts = markdown.replace("\r\n", "\n").split("(?m)^## ");   // Windows 上检出的文件是 \r\n
        String doc = parts[0].strip();
        if (!doc.startsWith("# ")) throw new IllegalStateException("规则文档第一行必须是 # 标题：" + doc);
        doc = doc.substring(2).strip();

        List<RuleChunk> chunks = new ArrayList<>();
        for (int i = 1; i < parts.length; i++) {
            String[] titleAndText = parts[i].split("\n", 2);
            String text = titleAndText.length < 2 ? "" : titleAndText[1].strip();
            if (text.isEmpty()) throw new IllegalStateException("规则没有正文：" + doc + "/" + titleAndText[0]);
            chunks.add(new RuleChunk(doc, titleAndText[0].strip(), text));
        }
        return chunks;
    }

    // 按文件名排序：不同系统列出文件的顺序不一样，不排的话，同样的问题在本地和服务器上结果可能不同
    private static List<Resource> filesInOrder(String pattern) throws IOException {
        Resource[] files = new PathMatchingResourcePatternResolver().getResources(pattern);
        if (files.length == 0) throw new IllegalStateException("没有找到规则文档 " + pattern);
        return Arrays.stream(files).sorted(Comparator.comparing(Resource::getFilename)).toList();
    }

    private static void requireUnique(List<RuleChunk> chunks) {
        Set<String> ids = new HashSet<>();
        for (RuleChunk c : chunks) {
            if (!ids.add(c.id())) throw new IllegalStateException("规则标题重复：" + c.id());
        }
    }
}
