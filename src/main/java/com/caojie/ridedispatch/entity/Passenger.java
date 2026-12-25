package com.caojie.ridedispatch.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

// 乘客。目前只有游客，这张表的作用是分配唯一 id
@Data
@TableName("passenger")
public class Passenger {
    @TableId(type = IdType.AUTO)
    private Long id;
    private LocalDateTime createdAt;
}