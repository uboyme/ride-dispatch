package com.caojie.ridedispatch.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

// 叫车助手每一轮对话的记录，字段含义见建表语句
@Data
@TableName("assistant_trace")
public class AssistantTrace {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String sessionId;
    private Long passengerId;
    private String source;
    private String userText;
    private Integer choiceIndex;
    private String promptVersion;
    private String modelInput;
    private String modelOutput;
    private String agent;
    private String outcome;
    private String cardId;
    private Boolean ordered;           // 插入时为空，用数据库默认值 0；下单成功后由 TraceRecorder.markOrdered 改成 1
    private String replyText;
    private Integer modelMs;
    private Integer mapMs;
    private Integer totalMs;
    private Integer promptTokens;
    private Integer completionTokens;
    private Integer errorCode;
    private String evalCase;
    private Boolean evalPass;
    private LocalDateTime createdAt;   // 插入时为空，MyBatis-Plus 不写这一列，由数据库默认值填
}