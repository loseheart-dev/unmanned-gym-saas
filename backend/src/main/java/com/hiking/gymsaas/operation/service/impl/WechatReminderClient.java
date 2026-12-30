package com.hiking.gymsaas.operation.service.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;

@Component
@Profile("!bootstrap")
class WechatReminderClient {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private static final String PREFIX = "app.wechat.reminders.";
    private final RestClient http;
    final String appId;
    private final String secret, state;
    private final Map<String,Template> templates = new LinkedHashMap<>();
    private String token;
    private long expiresAt;

    record Template(String id, Map<String,String> fields) {}

    WechatReminderClient(RestClient.Builder builder, Environment env) {
        http = builder.baseUrl("https://api.weixin.qq.com/cgi-bin").build();
        appId = env.getProperty("app.wechat.app-id","");
        secret = env.getProperty("app.wechat.app-secret","");
        state = env.getProperty(PREFIX+"state","trial");
        if (!env.getProperty(PREFIX+"enabled",Boolean.class,false)) return;
        if (appId.isBlank() || secret.isBlank() || !Set.of("developer","trial","formal").contains(state))
            throw new IllegalArgumentException("Check WeChat reminder credentials and state");
        for (var kind : List.of("ENTRY","END")) {
            var key = PREFIX + kind.toLowerCase(Locale.ROOT);
            var id = env.getProperty(key+"-id","").trim();
            if (id.isEmpty()) continue;
            var fields = new LinkedHashMap<String,String>();
            for (var field : env.getProperty(key+"-fields","").split(",")) {
                String[] pair = field.trim().split("=",2);
                if (pair.length!=2 || !(pair[0].matches("thing[0-9]+") && Set.of("store","note").contains(pair[1])
                        || pair[0].matches("time[0-9]+") && pair[1].equals("time"))
                        || fields.put(pair[0],pair[1])!=null)
                    throw new IllegalArgumentException("Check "+key+"-fields");
            }
            if (!id.matches("[A-Za-z0-9_-]{1,128}") || templates.values().stream().anyMatch(t->t.id.equals(id)))
                throw new IllegalArgumentException("Check "+key+"-id");
            templates.put(kind,new Template(id,fields));
        }
        if (templates.isEmpty()) throw new IllegalArgumentException("Missing WeChat reminder templates");
    }

    String templateId(String kind) {
        Template t=templates.get(kind);
        return t==null ? null : t.id;
    }

    boolean enabled() { return !templates.isEmpty(); }

    private synchronized String accessToken() throws Exception {
        if (token!=null && System.currentTimeMillis()<expiresAt) return token;
        // 微信网关会对分块请求返回 HTTP 412。预先序列化，使请求携带准确的 Content-Length。
        byte[] payload=JSON.writeValueAsBytes(Map.of("grant_type","client_credential",
                "appid",appId,"secret",secret,"force_refresh",false));
        String body=http.post().uri("/stable_token").contentType(MediaType.APPLICATION_JSON)
                .body(payload).retrieve().body(String.class);
        JsonNode result=JSON.readTree(body);
        String value=result.path("access_token").asText("");
        if (value.isBlank()) throw new IllegalStateException("WeChat token unavailable");
        expiresAt=System.currentTimeMillis()+Math.max(0,result.path("expires_in").asInt()-120)*1000L;
        return token=value;
    }

    // 获取凭证失败时尚未尝试发送。发出请求后超时则无法确认是否已消耗一次性授权。
    enum Result { SENT, RETRY, FAILED, UNKNOWN }
    record Outcome(Result result, Integer code) {}

    Outcome send(String kind, String openid, String store, LocalDateTime utc, long target) {
        Template template=templates.get(kind);
        var data=new LinkedHashMap<String,Object>();
        boolean entry="ENTRY".equals(kind);
        template.fields.forEach((field,source)->{
            String value=switch (source) {
                case "store" -> store.substring(0,store.offsetByCodePoints(0,Math.min(20,store.codePointCount(0,store.length()))));
                case "time" -> TIME.format(utc.plusHours(8));
                default -> entry ? "预约即将开始，请按时到店" : "训练即将结束，请续时或安排离场";
            };
            data.put(field,Map.of("value",value));
        });
        String key;
        try { key=accessToken(); }
        catch (Exception unavailable) { return new Outcome(Result.RETRY,null); }
        try {
            byte[] payload=JSON.writeValueAsBytes(Map.of(
                    "touser",openid,"template_id",template.id,"data",data,"miniprogram_state",state,
                    "page","pages/index?"+(entry?"reminderOrder":"reminderVisit")+"="+target));
            var body=http.post().uri("/message/subscribe/send?access_token={token}",key)
                    .contentType(MediaType.APPLICATION_JSON).body(payload).retrieve().body(String.class);
            var code=JSON.readTree(body).path("errcode");
            if (!code.isIntegralNumber()) return new Outcome(Result.UNKNOWN,null);
            int error=code.asInt();
            if (error==40001 || error==40014 || error==42001) {
                synchronized (this) { if (key.equals(token)) token=null; }
                return new Outcome(Result.RETRY,error);
            }
            return new Outcome(error==0 ? Result.SENT : error==-1 ? Result.RETRY : Result.FAILED,error);
        } catch (Exception unknown) {
            // 不记录含 access_token 的请求 URL 或用户标识。
            return new Outcome(Result.UNKNOWN,null);
        }
    }
}
