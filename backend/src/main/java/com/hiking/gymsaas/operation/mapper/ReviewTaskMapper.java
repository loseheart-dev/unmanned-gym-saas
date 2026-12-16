package com.hiking.gymsaas.operation.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;
import com.hiking.gymsaas.operation.model.entity.ReviewTask;
import java.time.LocalDateTime;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Result;
import org.apache.ibatis.annotations.ResultMap;
import org.apache.ibatis.annotations.Results;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import org.springframework.stereotype.Repository;

/**
 * 6.9/6.10 的复核待办联动：故障取消/赔付必须引用本商家未解决的复核待办。
 * 商户范围显式绑定 merchant_id（调用方为 ADMIN 身份，服务层已校验）。
 */
@Mapper
@Repository("operationReviewTaskMapper")
@InterceptorIgnore(tenantLine = "true")
public interface ReviewTaskMapper {

    @Select("SELECT * FROM review_task WHERE id = #{id} AND merchant_id = #{merchantId} FOR UPDATE")
    @Results(id = "reviewTaskRow", value = @Result(column = "evidence", property = "evidence",
            typeHandler = JacksonTypeHandler.class))
    ReviewTask lockScoped(@Param("id") long id, @Param("merchantId") long merchantId);

    @Update("UPDATE review_task SET status = 'RESOLVED', resolution = #{resolution}, resolved_by = #{adminId}, "
            + "resolved_at = #{now} WHERE id = #{id} AND merchant_id = #{merchantId} "
            + "AND status IN ('OPEN','PROCESSING')")
    int resolve(@Param("id") long id, @Param("merchantId") long merchantId,
                @Param("resolution") String resolution, @Param("adminId") long adminId,
                @Param("now") LocalDateTime now);
}
