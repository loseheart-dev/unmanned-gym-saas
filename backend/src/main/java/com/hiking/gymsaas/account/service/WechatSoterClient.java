package com.hiking.gymsaas.account.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.hiking.gymsaas.common.exception.BusinessException;
import com.hiking.gymsaas.common.exception.ErrorCode;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

@Component
@Profile("!bootstrap")
public class WechatSoterClient {
    private final RestClient client;
    private final String appId, secret;
    private String token;
    private long expires;

    public WechatSoterClient(RestClient.Builder builder,@Value("${app.wechat.app-id:}") String appId,
                             @Value("${app.wechat.app-secret:}") String secret) {
        this.client=builder.baseUrl("https://api.weixin.qq.com").build();
        this.appId=appId;
        this.secret=secret;
    }

    public boolean enabled() { return !appId.isBlank() && !secret.isBlank(); }

    private JsonNode post(String path,Map<String,String> input,Object... args) {
        try {
            String body=client.post().uri(path,args).body(input).retrieve().body(String.class);
            var result=JsonMapper.builder().build().readTree(body);
            if (result!=null && result.isObject()) return result;
        } catch (Exception ignored) {
            // Neither the access token in the URL nor device identifiers belong in error responses or logs.
        }
        throw new BusinessException(ErrorCode.DEPENDENCY_UNAVAILABLE);
    }

    private synchronized String accessToken() {
        if (!enabled()) throw new BusinessException(ErrorCode.CAPABILITY_UNSUPPORTED);
        if (token==null || System.currentTimeMillis()>=expires) {
            var result=post("/cgi-bin/stable_token",Map.of("grant_type","client_credential","appid",appId,"secret",secret));
            var value=result.path("access_token").asText("");
            int ttl=result.path("expires_in").asInt();
            if (value.isBlank() || ttl<=0) throw new BusinessException(ErrorCode.DEPENDENCY_UNAVAILABLE);
            token=value;
            expires=System.currentTimeMillis()+Math.max(0,ttl-120)*1000L;
        }
        return token;
    }

    public boolean verify(String openid,String original,String signature) {
        String current=accessToken();
        var answer=post("/cgi-bin/soter/verify_signature?access_token={token}",
                Map.of("openid",openid,"json_string",original,"json_signature",signature),current);
        int error=answer.path("errcode").asInt();
        if (error==40001 || error==42001) synchronized(this) {
            if (current.equals(token)) expires=0;
        }
        if (error!=0 || !answer.path("is_ok").isBoolean()) throw new BusinessException(ErrorCode.DEPENDENCY_UNAVAILABLE);
        return answer.path("is_ok").booleanValue();
    }
}
