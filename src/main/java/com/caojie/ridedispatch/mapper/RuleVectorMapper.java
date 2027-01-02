package com.caojie.ridedispatch.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.caojie.ridedispatch.entity.RuleVector;
import org.apache.ibatis.annotations.Insert;

public interface RuleVectorMapper extends BaseMapper<RuleVector> {

    // 已经有了就跳过：两个实例同时启动，会算出同样的内容，后写的不该报错
    @Insert("INSERT IGNORE INTO rule_vector (text_hash, vector) VALUES (#{textHash}, #{vector})")
    int saveIfAbsent(RuleVector vector);
}