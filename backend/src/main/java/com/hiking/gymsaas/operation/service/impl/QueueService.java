package com.hiking.gymsaas.operation.service.impl;

import com.hiking.gymsaas.common.security.CurrentIdentity;
import com.hiking.gymsaas.operation.mapper.QueueMapper;
import com.hiking.gymsaas.operation.service.AuditService;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

@Service
@Profile("!bootstrap")
@RequiredArgsConstructor
public class QueueService {
    private final QueueMapper queue;
    private final AuditService audit;

    public void release(long actor) {
        long merchant=CurrentIdentity.merchantId();
        for (long id:queue.pending(merchant,actor)) {
            transfer(id,actor,null,"员工权限变更，退回待领取队列","待领取");
        }
    }

    public void transfer(long id,Long before,Long target,String reason,String name) {
        long merchant=CurrentIdentity.merchantId();
        queue.assign(merchant,id,target);
        queue.history(merchant,id,CurrentIdentity.admin().id(),target==null?"退回队列":"转交给 "+name,reason,false);
        Map<String,Object> detail=new LinkedHashMap<>();
        detail.put("summary","调整任务负责人");
        detail.put("before",before);
        detail.put("after",target);
        audit.append(merchant,"REVIEW_HANDED_OFF","REVIEW_TASK",id,reason,detail);
    }
}
