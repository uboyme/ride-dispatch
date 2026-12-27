package com.caojie.ridedispatch.assistant.stats;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

// 每种结局有多少句，结局的含义见 TraceOutcome
@Data
@NoArgsConstructor
@AllArgsConstructor
public class OutcomeCount {
    private String outcome;
    private long turns;
}
