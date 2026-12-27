package com.caojie.ridedispatch.assistant.stats;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDate;

// 某一天有多少次对话
@Data
@NoArgsConstructor
@AllArgsConstructor
public class DaySessions {
    private LocalDate day;
    private long sessions;
}
