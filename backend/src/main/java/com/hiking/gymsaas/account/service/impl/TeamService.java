package com.hiking.gymsaas.account.service.impl;

import com.hiking.gymsaas.account.mapper.StaffMapper;
import com.hiking.gymsaas.account.service.StaffRules;
import com.hiking.gymsaas.common.exception.*;
import com.hiking.gymsaas.common.idempotency.IdempotencyService;
import com.hiking.gymsaas.common.idempotency.IdempotencyService.Outcome;
import com.hiking.gymsaas.common.security.CurrentIdentity;
import com.hiking.gymsaas.common.web.ConfigurationEtags;
import com.hiking.gymsaas.operation.model.dto.DeskRequests.*;
import com.hiking.gymsaas.operation.model.vo.DeskViews.*;
import com.hiking.gymsaas.operation.service.AuditService;
import com.hiking.gymsaas.operation.service.impl.QueueService;
import java.time.*;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
@Profile("!bootstrap")
@RequiredArgsConstructor
public class TeamService {
    private final JdbcTemplate db;
    private final StaffMapper staff;
    private final IdempotencyService requests;
    private final QueueService queue;
    private final AuditService audit;

    public Map<String,Object> team() {
        long m=CurrentIdentity.merchantId();
        return Map.of("roles",db.queryForList("SELECT id,name,permissions::text AS permissions,version FROM staff_role WHERE merchant_id=? ORDER BY id",m),
            "staff",db.queryForList("""
                SELECT id,username,role,permissions::text AS permissions,status,custom_role_id "roleId",store_scope::text "storeIds",token_version version
                FROM admin_user WHERE merchant_id=? AND removed_at IS NULL ORDER BY id
                """,m),
            "stores",db.queryForList("SELECT id,name,service_phone phone FROM store WHERE merchant_id=? ORDER BY id",m));
    }

    public Result save(Role role,String key) {
        StaffRules.validatePermissions("OPERATOR",role.permissions());
        long m=CurrentIdentity.merchantId();
        String permissions=new com.fasterxml.jackson.databind.ObjectMapper().valueToTree(role.permissions()).toString();
        return requests.execute("saveTeamRole","POST","/api/v1/admin/team/roles",key,role,Result.class,()->{
            long id;
            if (role.id()==null) {
                db.update("INSERT INTO staff_role(merchant_id,name,permissions) VALUES(?,?,?)",m,role.name().strip(),permissions);
                id=db.queryForObject("SELECT lastval()",Long.class);
            } else {
                id=role.id();
                if (db.update("UPDATE staff_role SET name=?,permissions=?,version=version+1 WHERE merchant_id=? AND id=? AND version=?",
                        role.name().strip(),permissions,m,id,role.version())!=1) throw new BusinessException(ErrorCode.STATE_CONFLICT);
                var members=db.queryForList("SELECT id FROM admin_user WHERE merchant_id=? AND custom_role_id=? FOR UPDATE",Long.class,m,id);
                if (!role.permissions().contains("REVIEW_HANDLE")) members.forEach(queue::release);
                db.update("UPDATE admin_user SET permissions=?,token_version=token_version+1 WHERE merchant_id=? AND custom_role_id=?",permissions,m,id);
            }
            audit.append(m,"ROLE_CONFIGURED","ROLE",id,role.name().strip(),Map.of("summary","配置岗位权限","permissions",role.permissions()));
            return new Outcome<>(200,new Result(id));
        }).data();
    }

    public Result assign(long id,Assignment input,String key) {
        long m=CurrentIdentity.merchantId();
        return requests.execute("assignRole","PUT","/api/v1/admin/team/staff/"+id,key,input,Result.class,()->{
            var person=staff.lockStaff(id);
            if (person==null) throw new BusinessException(ErrorCode.NOT_FOUND);
            if ("mono_demo".equals(person.getUsername())) throw new BusinessException(ErrorCode.FORBIDDEN);
            if (!"OPERATOR".equals(person.getRole()) || !input.version().equals(person.getTokenVersion()))
                throw new BusinessException(ErrorCode.STATE_CONFLICT);
            if (input.storeIds()!=null) for (long store:input.storeIds()) {
                if (db.queryForList("SELECT id FROM store WHERE id=? AND merchant_id=? FOR SHARE",store,m).isEmpty())
                    throw new BusinessException(ErrorCode.NOT_FOUND);
            }
            String permissions="[]";
            if (input.roleId()!=null) {
                var roles=db.queryForList("SELECT permissions FROM staff_role WHERE merchant_id=? AND id=? FOR SHARE",String.class,m,input.roleId());
                if (roles.isEmpty()) throw new BusinessException(ErrorCode.NOT_FOUND);
                permissions=roles.getFirst();
            }
            queue.release(id);
            db.update("""
                UPDATE admin_user SET custom_role_id=?,store_scope=?,permissions=?,token_version=token_version+1
                WHERE merchant_id=? AND id=?
                """,input.roleId(),Objects.toString(input.storeIds(),null),permissions,m,id);
            audit.append(m,"STAFF_SCOPE_CHANGED","ADMIN",id,"调整岗位和门店范围",Map.of("summary","调整岗位和门店范围","after",input));
            return new Outcome<>(200,new Result(id));
        }).data();
    }

    public Removal remove(long id,String etag,String key) {
        long m=CurrentIdentity.merchantId();
        return requests.execute("removeStaff","DELETE","/api/v1/admin/staff/"+id,key,Objects.toString(etag,""),Removal.class,()->{
            var admins=staff.lockActiveAdmins();
            var person=staff.lockStaff(id);
            if (person==null) throw new BusinessException(ErrorCode.NOT_FOUND);
            if ("mono_demo".equals(person.getUsername())) throw new BusinessException(ErrorCode.FORBIDDEN);
            ConfigurationEtags.requireMatch(etag,StaffRules.etag(person.getRole(),person.getPermissions(),person.getStatus()));
            if (id==CurrentIdentity.admin().id() || (StaffRules.isActiveAdmin(person.getRole(),person.getStatus()) && admins.size()<=1))
                throw new BusinessException(ErrorCode.STATE_CONFLICT);
            queue.release(id);
            var now=OffsetDateTime.now(ZoneOffset.UTC).truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
            db.update("""
                UPDATE admin_user SET removed_at=?,status='DISABLED',permissions=jsonb_build_array(),custom_role_id=NULL,
                store_scope=NULL,token_version=token_version+1 WHERE merchant_id=? AND id=?
                """,now.toLocalDateTime(),m,id);
            audit.append(m,"STAFF_REMOVED","ADMIN",id,"STAFF_REMOVED",Map.of("summary","移除员工","username",person.getUsername()));
            return new Outcome<>(200,new Removal(id,"REMOVED",now));
        }).data();
    }
}
