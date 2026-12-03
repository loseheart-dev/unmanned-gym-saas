package com.hiking.gymsaas.card.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.hiking.gymsaas.card.model.entity.CardProduct;
import org.apache.ibatis.annotations.Mapper;

/** 卡产品读写（公开读 + 后台维护）。 */
@Mapper
@InterceptorIgnore(tenantLine = "true")
public interface CardProductMapper extends BaseMapper<CardProduct> {

    @org.apache.ibatis.annotations.Select("SELECT * FROM card_product WHERE id = #{id} FOR UPDATE")
    CardProduct lockProduct(long id);
}