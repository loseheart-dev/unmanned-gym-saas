package com.hiking.gymsaas.operation.mapper;

import java.util.List;
import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import org.apache.ibatis.annotations.*;

@Mapper
@InterceptorIgnore(tenantLine="true")
public interface QueueMapper {
    @Select("SELECT id FROM review_task WHERE merchant_id=#{merchant} AND assignee_admin_id=#{actor} AND status<>'RESOLVED' FOR UPDATE")
    List<Long> pending(long merchant,long actor);

    @Update("""
        UPDATE review_task SET status=CASE WHEN CAST(#{target} AS bigint) IS NULL THEN 'OPEN' ELSE 'PROCESSING' END,assignee_admin_id=#{target},
        updated_at=GREATEST(LOCALTIMESTAMP(3),updated_at+INTERVAL '1 millisecond')
        WHERE merchant_id=#{merchant} AND id=#{id} AND status<>'RESOLVED'
        """)
    int assign(long merchant, long id, Long target);

    @Insert("INSERT INTO task_history(merchant_id,task_id,actor_id,action_name,content,visible) VALUES(#{merchant},#{id},#{actor},#{action},#{content},#{visible})")
    void history(long merchant,long id,Long actor,String action,String content,boolean visible);
}
