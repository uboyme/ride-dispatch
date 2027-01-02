package com.caojie.ridedispatch.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

// 算好的规则向量，字段含义见建表语句
@Data
@TableName("rule_vector")
public class RuleVector {
    @TableId(type = IdType.INPUT)      // 主键是内容的指纹，自己算，不自增
    private String textHash;
    private byte[] vector;
    private LocalDateTime createdAt;
}