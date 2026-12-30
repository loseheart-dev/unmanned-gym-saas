package com.hiking.gymsaas.maintenance.service.impl;

import com.fasterxml.jackson.core.*;
import com.fasterxml.jackson.databind.*;
import com.hiking.gymsaas.common.exception.*;
import com.hiking.gymsaas.common.security.*;
import com.hiking.gymsaas.maintenance.mapper.DemoDataRepository;
import com.hiking.gymsaas.maintenance.model.dto.Edit;
import com.hiking.gymsaas.maintenance.model.vo.Preview;
import java.util.*;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Profile("!bootstrap")
public class DemoDataService {
    private final DemoDataRepository repo;
    private final ObjectMapper json = new ObjectMapper()
        .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    private final String ownerDigest;
    private final jakarta.servlet.http.HttpServletRequest request;

    public DemoDataService(DemoDataRepository repo, jakarta.servlet.http.HttpServletRequest request,
            @org.springframework.beans.factory.annotation.Value("${MONO_OWNER_KEY_SHA256:}") String ownerDigest) {
        this.repo=repo;
        this.request=request;
        this.ownerDigest=ownerDigest;
    }

    // No role, permission string or JWT claim can provision this identity.
    Identity owner() {
        var user=CurrentIdentity.admin();
        String key=request.getHeader("X-Mono-Owner-Key");
        if (!"ADMIN".equals(user.role()) || user.storeIds()!=null ||
                key==null || key.length()!=43 || !ownerDigest.matches("[0-9a-f]{64}"))
            throw new BusinessException(ErrorCode.FORBIDDEN);
        try {
            byte[] actual=java.security.MessageDigest.getInstance("SHA-256")
                .digest(key.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            if (!java.security.MessageDigest.isEqual(actual, HexFormat.of().parseHex(ownerDigest)) ||
                    !repo.isOwner(user)) throw new BusinessException(ErrorCode.FORBIDDEN);
        } catch(java.security.NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
        return user;
    }

    public Map<String,String> catalog() { owner(); return repo.catalog(); }
    public List<Edit> exportRows(String table,long after,Long id) {
        var a=owner();
        require(after>=0 && (id==null || id>0));
        return repo.rows(a.merchantId(),table,after,id);
    }

    private void require(boolean valid) {
        if (!valid) throw new BusinessException(ErrorCode.VALIDATION_ERROR);
    }

    @Transactional
    public Preview preview(byte[] payload) {
        var user=owner();
        JsonNode rows;
        try { rows=json.readTree(payload); }
        catch(java.io.IOException e) { throw new BusinessException(ErrorCode.VALIDATION_ERROR); }
        require(rows!=null && rows.isArray() && !rows.isEmpty() && rows.size()<=500);
        var changes=new TreeMap<String,Edit>();
        var seen=new HashSet<String>();
        for (var r:rows) {
            require(r.isObject() && r.size()==4 && r.path("field").isTextual() &&
                (r.path("original").isTextual() || r.path("original").isNull()) &&
                (r.path("value").isTextual() || r.path("value").isNull()) &&
                r.path("id").isIntegralNumber() && r.path("id").canConvertToLong());
            var e=new Edit(r.get("field").asText(),r.get("id").longValue(),r.get("original").textValue(),r.get("value").textValue());
            require(seen.add(e.key()) && e.id()>0 && e.field().length()<100);
            repo.validateField(e);
            if (Objects.equals(e.original(),e.value())) continue;
            require(e.value()==null || (e.value().length()<=65536 && e.value().indexOf(0)<0));
            changes.put(e.key(),e);
        }
        var edits=List.copyOf(changes.values());
        if (edits.isEmpty()) return new Preview(null,edits,false);
        // Validate the actual PostgreSQL constraints without persisting any business change.
        var tx=org.springframework.transaction.interceptor.TransactionAspectSupport.currentTransactionStatus();
        var savepoint=tx.createSavepoint();
        try { repo.apply(user.merchantId(),edits); }
        finally { tx.rollbackToSavepoint(savepoint); tx.releaseSavepoint(savepoint); }
        UUID batch=UUID.randomUUID();
        try { repo.stage(user,batch,json.writeValueAsString(edits)); }
        catch(JsonProcessingException e) { throw new IllegalStateException(e); }
        return new Preview(batch,edits,false);
    }

    @Transactional
    public Preview apply(UUID id) {
        var user=owner();
        var batch=repo.lock(user,id);
        if (!batch.applied() && batch.expired()) throw new BusinessException(ErrorCode.PREVIEW_STALE);
        List<Edit> edits;
        try { edits=List.of(json.readValue(batch.json(),Edit[].class)); }
        catch(JsonProcessingException e) { throw new IllegalStateException(e); }
        if (!batch.applied()) {
            repo.apply(user.merchantId(),edits);
            repo.finish(user,id);
        }
        return new Preview(id,edits,true);
    }
}
