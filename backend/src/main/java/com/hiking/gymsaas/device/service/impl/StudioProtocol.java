package com.hiking.gymsaas.device.service.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hiking.gymsaas.common.security.DevAccess;
import jakarta.servlet.http.HttpServletRequest;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.interfaces.RSAKey;
import java.security.spec.X509EncodedKeySpec;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import javax.crypto.Cipher;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.web.servlet.context.ServletWebServerInitializedEvent;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** The loopback transport uses the vendor's form posts and EPS envelope. No vendor credentials are loaded. */
@Component
@Profile("(mock-demo | local) & !prod & !production & !real & !bootstrap")
@ConditionalOnProperty(name="app.studio.protocol",havingValue="true")
public class StudioProtocol {
    public static final String PREFIX="/simulator";
    public static final String SAAS="/api/component/saas/";
    public static final String TOKEN="/api/lapp/token/get";
    public static final String CALLBACK="/events";
    public static final String HEADER="X-Mono-Loopback";
    static final List<Integer> TYPES=List.of(10004,10005,10006,10007);
    private final HttpClient http=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8))
            .proxy(HttpClient.Builder.NO_PROXY).followRedirects(HttpClient.Redirect.NEVER).build();
    private final ObjectMapper json;
    private final String access=secret(), guard=secret(), appSecret=secret();
    private final Map<Integer,KeyPair> keys=new ConcurrentHashMap<>();
    private final Map<Integer,PublicKey> subscriptions=new ConcurrentHashMap<>();
    private volatile String root;
    private String token;
    private long expiry;

    public StudioProtocol(ObjectMapper json, DevAccess dev) {
        this.json=json;
        if (!dev.studio()) throw new IllegalStateException("Simulator requires a dedicated demo profile and studio");
    }
    @EventListener
    public void started(ServletWebServerInitializedEvent event) {
        root="http://127.0.0.1:"+event.getWebServer().getPort()+event.getApplicationContext().getServletContext().getContextPath()+PREFIX;
    }
    public boolean ready() { return root!=null; }
    private static String secret() {
        byte[] value=new byte[32];
        new SecureRandom().nextBytes(value);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(value);
    }
    private static boolean equal(String expected,String supplied) {
        return supplied!=null && MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),supplied.getBytes(StandardCharsets.UTF_8));
    }
    public boolean allowed(HttpServletRequest request) {
        if (!"127.0.0.1".equals(request.getRemoteAddr()) || !"127.0.0.1".equals(request.getLocalAddr()))
            return false;
        // Direct simulator calls never pass through a proxy. Forwarding headers can only deny access.
        for (var names=request.getHeaderNames(); names.hasMoreElements();) {
            String name=names.nextElement().toLowerCase(Locale.ROOT);
            if (name.equals("forwarded") || name.startsWith("x-forwarded-")
                    || name.equals("x-real-ip") || name.equals("via")) return false;
        }
        var values=request.getHeaders(HEADER);
        return values.hasMoreElements() && equal(guard,values.nextElement()) && !values.hasMoreElements();
    }
    public boolean valid(String value) { return equal(access,value); }
    public Map<String,Object> token(Map<String,String> form) {
        if (!"mono-local".equals(form.get("appKey")) || !equal(appSecret,form.get("appSecret")))
            throw new IllegalArgumentException();
        return Map.of("accessToken",access,"expireTime",System.currentTimeMillis()+3600000);
    }
    public void subscribe(int type,String url) {
        if (!TYPES.contains(type) || !(root+CALLBACK+"/"+type).equals(url)) throw new IllegalArgumentException();
        keys.computeIfAbsent(type,k->{
            try {
                var generator=KeyPairGenerator.getInstance("RSA");
                // EPS private-key encoding is a legacy compatibility format. Access is independently authenticated.
                generator.initialize(2048);
                return generator.generateKeyPair();
            } catch (GeneralSecurityException e) { throw new IllegalStateException(e); }
        });
    }
    public Map<String,Object> info(int type) {
        if (!keys.containsKey(type)) throw new IllegalArgumentException();
        return Map.of("id",type,"msgType",type,"isEnable",1,"remarks","MONO","postUrl",root+CALLBACK+"/"+type,
                "publicKey", Base64.getEncoder().encodeToString(keys.get(type).getPublic().getEncoded()));
    }
    public List<?> list() { return keys.keySet().stream().sorted().map(this::info).toList(); }

    private static String encode(String text) { return URLEncoder.encode(text,StandardCharsets.UTF_8); }
    private JsonNode send(String path,String body,String mime,long ref) throws Exception {
        var request=HttpRequest.newBuilder(URI.create(root+path)).timeout(Duration.ofSeconds(8))
                .header(HEADER,guard).header("Content-Type",mime).header("X-Mono-Delivery",Long.toString(ref))
                .POST(HttpRequest.BodyPublishers.ofString(body)).build();
        var response=http.send(request,HttpResponse.BodyHandlers.ofByteArray());
        if (response.statusCode()!=200) throw new IllegalStateException("Simulator HTTP "+response.statusCode());
        var result=json.readTree(response.body());
        if (!Set.of("200","saas-200").contains(result.path("code").asText()))
            throw new IllegalStateException("Simulator rejected delivery");
        return result.path("data");
    }
    private JsonNode form(String path,Map<String,String> data,long ref) throws Exception {
        String body=data.entrySet().stream().map(p->encode(p.getKey())+"="+encode(p.getValue())).collect(Collectors.joining("&"));
        return send(path,body,"application/x-www-form-urlencoded",ref);
    }
    public synchronized JsonNode call(String path, Map<String,String> data,long ref) throws Exception {
        if (System.currentTimeMillis()+5000>=expiry) {
            var reply=form(TOKEN,Map.of("appKey","mono-local","appSecret",appSecret),0);
            token=reply.required("accessToken").asText();
            expiry=reply.required("expireTime").asLong();
        }
        var fields=new HashMap<>(data);
        fields.put("accessToken",token);
        return form(SAAS+path,fields,ref);
    }
    public void connect() throws Exception {
        for (int type:TYPES) if (!subscriptions.containsKey(type)) {
            var arg=Map.of("msgType",String.valueOf(type));
            call("subscription/add",Map.of("msgType",String.valueOf(type),"postUrl",root+CALLBACK+"/"+type,"remarks","MONO"),0);
            String encoded=call("subscription/info",arg,0).required("publicKey").asText();
            subscriptions.put(type,KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(encoded))));
        }
    }
    static byte[] blocks(byte[] input, Key key, int mode) throws GeneralSecurityException {
        var cipher=Cipher.getInstance("RSA/ECB/PKCS1Padding");
        cipher.init(mode,key);
        int width=(((RSAKey)key).getModulus().bitLength()+7)/8-(mode==Cipher.ENCRYPT_MODE?11:0);
        if (input.length==0 || (mode==Cipher.DECRYPT_MODE && input.length%width!=0)) throw new GeneralSecurityException();
        var bytes=new ByteArrayOutputStream();
        for(int from=0;from<input.length;from+=width)
            bytes.writeBytes(cipher.doFinal(input,from,Math.min(width,input.length-from)));
        return bytes.toByteArray();
    }
    String encrypt(int type,List<JsonNode> bodies) throws Exception {
        var alerts=bodies.stream().map(b->Map.of("msgType",type,"body",b)).toList();
        var bytes=json.writeValueAsBytes(Map.of("eps",Map.of("alert",alerts)));
        return Base64.getEncoder().encodeToString(blocks(bytes,keys.get(type).getPrivate(),Cipher.ENCRYPT_MODE));
    }
    void push(int type,JsonNode body) throws Exception {
        send(CALLBACK+"/"+type,encrypt(type,List.of(body)),"application/json",0);
    }
    public JsonNode decrypt(int type,String encoded) {
        try {
            if (encoded.length()>65536 || !subscriptions.containsKey(type)) throw new IllegalArgumentException();
            byte[] bytes=blocks(Base64.getDecoder().decode(encoded),subscriptions.get(type),Cipher.DECRYPT_MODE);
            var alerts=json.readTree(bytes).required("eps").required("alert");
            if (!alerts.isArray() || alerts.isEmpty() || alerts.size()>50) throw new IllegalArgumentException();
            for (var alert:alerts) if (alert.required("msgType").asInt()!=type || !alert.required("body").isObject())
                throw new IllegalArgumentException();
            return alerts;
        } catch (Exception ex) { throw new IllegalArgumentException("Invalid EPS envelope"); }
    }
}
