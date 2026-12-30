package com.hiking.gymsaas.device.service.impl;

import static org.junit.jupiter.api.Assertions.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hiking.gymsaas.common.security.DevAccess;
import java.security.KeyFactory;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;

class StudioProtocolSecurityTest {
    private final ObjectMapper json = new ObjectMapper();
    private final StudioProtocol protocol;

    StudioProtocolSecurityTest() {
        var env = new MockEnvironment().withProperty("app.studio.enabled", "true");
        env.setActiveProfiles("mock-demo");
        protocol = new StudioProtocol(json, new DevAccess(env, false, ""));
    }

    @Test void onlyDirectLoopbackWithOneValidGuardIsAccepted() {
        var request = new MockHttpServletRequest();
        request.setLocalAddr("127.0.0.1");
        request.setRemoteAddr("127.0.0.1");
        assertFalse(protocol.allowed(request));
        var guard = ReflectionTestUtils.getField(protocol, "guard");
        request.addHeader(StudioProtocol.HEADER, guard);
        assertTrue(protocol.allowed(request));
        for (String header : List.of("Forwarded", "X-Forwarded-For", "X-Real-IP", "Via")) {
            request.addHeader(header, "127.0.0.1");
            assertFalse(protocol.allowed(request));
            request.removeHeader(header);
        }
        request.setRemoteAddr("192.0.2.1");
        assertFalse(protocol.allowed(request));
        request.setRemoteAddr("127.0.0.1");
        request.setLocalAddr("192.0.2.2");
        assertFalse(protocol.allowed(request));
        request.setLocalAddr("127.0.0.1");
        request.addHeader(StudioProtocol.HEADER, guard);
        assertFalse(protocol.allowed(request));
    }

    @Test void subscriptionSupportsMultiBlockEventsWithStrongKeys() throws Exception {
        String root = "http://127.0.0.1:8080/api/v1/simulator";
        ReflectionTestUtils.setField(protocol, "root", root);
        protocol.subscribe(10004, root + "/events/10004");
        var encoded = (String) protocol.info(10004).get("publicKey");
        var key = (RSAPublicKey) KeyFactory.getInstance("RSA").generatePublic(
                new X509EncodedKeySpec(Base64.getDecoder().decode(encoded)));
        assertTrue(key.getModulus().bitLength() >= 2048);
        var body = json.createObjectNode().put("message", "门禁".repeat(150));
        var envelope = protocol.encrypt(10004, List.of(body));
        var data = StudioProtocol.blocks(Base64.getDecoder().decode(envelope), key, javax.crypto.Cipher.DECRYPT_MODE);
        assertEquals(body, json.readTree(data).at("/eps/alert/0/body"));
    }
}
