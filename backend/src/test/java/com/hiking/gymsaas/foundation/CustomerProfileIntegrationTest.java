package com.hiking.gymsaas.foundation;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hiking.gymsaas.account.service.WechatLoginClient;
import com.hiking.gymsaas.common.util.JsonSnapshots;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@ActiveProfiles("local")
@EnabledIfEnvironmentVariable(named = "FOUNDATION_DB_URL", matches = ".+")
class CustomerProfileIntegrationTest {
    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) {
        FoundationTestProperties.configure(registry);
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate db;
    @Autowired JsonSnapshots snapshots;
    @MockitoBean WechatLoginClient wechat;
    private final String prefix = UUID.randomUUID().toString();

    private String login(String user) throws Exception {
        String code = UUID.randomUUID().toString();
        when(wechat.exchange(code)).thenReturn(new WechatLoginClient.WechatIdentity("profile-test", prefix + user));
        var result = mvc.perform(post("/app/auth/wechat-login").contentType("application/json")
                .content(json.writeValueAsBytes(Map.of("code", code)))).andExpect(status().isOk()).andReturn();
        return "Bearer " + json.readTree(result.getResponse().getContentAsByteArray()).at("/data/accessToken").asText();
    }

    private JsonNode me(String token) throws Exception {
        var result = mvc.perform(get("/app/me").header("Authorization", token)).andExpect(status().isOk()).andReturn();
        return json.readTree(result.getResponse().getContentAsByteArray()).path("data");
    }

    private JsonNode update(String token, String key, Map<String, ?> data, int expected) throws Exception {
        var response = mvc.perform(post("/app/me").header("Authorization", token).header("Idempotency-Key", prefix + key)
                .contentType("application/json").content(json.writeValueAsBytes(data)))
                .andExpect(status().is(expected)).andReturn().getResponse();
        return json.readTree(response.getContentAsByteArray()).path("data");
    }

    @Test void wechatBindingRequiresLatestCodeForThisAccountAndNumber() throws Exception {
        String customer = login("bind"), another = login("other");
        String path = "/app/me/phone-binding";
        String phone = "139" + String.format("%08d", java.util.concurrent.ThreadLocalRandom.current().nextInt(100000000));
        var issue = post(path + "/challenge").header("Authorization", customer)
                .contentType("application/json").content(json.writeValueAsBytes(Map.of("phone", phone)));
        var old = json.readTree(mvc.perform(issue).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsByteArray()).path("data");
        var active = json.readTree(mvc.perform(issue).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")))
                .andReturn().getResponse().getContentAsByteArray()).path("data");
        assertTrue(active.required("code").asText().matches("[0-9]{6}"));
        assertNotEquals(active.path("challengeId"), old.path("challengeId"));
        var body = json.createObjectNode().put("phone", phone);
        body.set("challengeId", old.path("challengeId"));
        body.set("phoneCode", old.path("code"));
        var bind = post(path).header("Authorization", customer).header("Idempotency-Key", prefix + "bind")
                .contentType("application/json");
        mvc.perform(bind.content(body.toString())).andExpect(status().isUnprocessableEntity());
        body.set("challengeId", active.path("challengeId"));
        body.set("phoneCode", active.path("code"));
        mvc.perform(post(path).header("Authorization", another).header("Idempotency-Key", prefix + "other")
                .contentType("application/json").content(body.toString())).andExpect(status().isUnprocessableEntity());
        mvc.perform(bind.content(body.put("phone", "138" + phone.substring(3)).toString()))
                .andExpect(status().isUnprocessableEntity());
        body.put("phone", phone);
        var request = bind.content(body.toString());
        String masked = "139****" + phone.substring(7);
        for (int i=0; i<2; i++) mvc.perform(request).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.phoneMasked").value(masked));
        assertEquals(masked, me(login("bind")).path("phoneMasked").asText());
        assertFalse(me(another).path("phoneVerified").asBoolean());
        mvc.perform(delete(path).header("Authorization", customer).header("Idempotency-Key", prefix + "delete"))
                .andExpect(status().isOk());
        mvc.perform(post(path).header("Authorization", customer).header("Idempotency-Key", prefix + "again")
                .contentType("application/json").content(body.toString())).andExpect(status().isUnprocessableEntity());
        assertFalse(me(customer).path("phoneVerified").asBoolean());
    }

    private static String photo(String format, int width) throws Exception {
        var output = new ByteArrayOutputStream();
        var image = new BufferedImage(width, 256, BufferedImage.TYPE_INT_RGB);
        var random = new java.util.Random(42);
        for (int y = 0; y < 256; y++) for (int x = 0; x < width; x++) image.setRGB(x, y, random.nextInt());
        assertTrue(ImageIO.write(image, format, output));
        output.writeBytes(new byte[]{1, 2, 3, 4});
        return "data:image/" + format + ";base64," + Base64.getEncoder().encodeToString(output.toByteArray());
    }

    @Test void skipAndSaveSurviveWechatLoginWithoutLeakingToAnotherCustomer() throws Exception {
        String first = login("new");
        assertTrue(me(first).required("needsProfile").asBoolean());
        db.update("INSERT INTO customer_user(wx_app_id,openid,nickname) VALUES ('profile-test',?,'   ')", prefix + "existing");
        String existing = login("existing");
        assertTrue(me(existing).required("needsProfile").asBoolean());
        assertFalse(update(first, "skip", Map.of("skipProfile", true), 200).required("needsProfile").asBoolean());
        assertFalse(me(login("new")).required("needsProfile").asBoolean());
        String png = photo("png", 256);
        var change = Map.of("nickname", "  小叶  ", "avatarData", png);
        var saved = update(existing, "save", change, 200);
        assertEquals("小叶", saved.path("nickname").asText());
        assertFalse(saved.required("needsProfile").asBoolean());
        String avatar = saved.required("avatarData").asText();
        assertTrue(avatar.startsWith("data:image/png;base64,") && avatar.length() > 65536);
        assertNotEquals(png, avatar);
        assertEquals(saved, update(existing, "save", change, 200));
        update(existing, "save", Map.of("nickname", "other"), 409);
        assertEquals(saved, me(login("existing")));
        assertTrue(me(first).path("avatarData").isNull());
        assertEquals("[REDACTED]", snapshots.redact(saved).path("avatarData").asText());
        assertEquals(0, db.queryForObject("SELECT count(*) FROM api_request WHERE idempotency_key=? AND result_snapshot::text LIKE '%avatar%'",
                Integer.class, prefix + "save"));
        mvc.perform(patch("/app/me").header("Authorization", existing).header("Idempotency-Key", prefix + "legacy")
                .contentType("application/json").content("{\"nickname\":\"Lin\"}")).andExpect(status().isOk());
        assertEquals(avatar, me(existing).path("avatarData").asText());
        var jpeg = update(existing, "jpeg", Map.of("avatarData", photo("jpeg", 320)), 200);
        assertEquals("Lin", jpeg.path("nickname").asText());
        assertTrue(jpeg.path("avatarData").asText().startsWith("data:image/jpeg;base64,"));
        var dev = mvc.perform(post("/dev/auth/customer-login").header("X-Dev-Key", FoundationTestProperties.DEV_KEY)
                .contentType("application/json").content("{\"fixtureKey\":\"CUSTOMER_B\"}")).andExpect(status().isOk()).andReturn();
        String token = json.readTree(dev.getResponse().getContentAsByteArray()).at("/data/accessToken").asText();
        assertFalse(me("Bearer " + token).required("needsProfile").asBoolean());
    }

    @Test void rejectsInvalidPhotosAndAttemptsToSelectAnotherAccount() throws Exception {
        String token = login("invalid");
        update(token, "id", Map.of("nickname", "A", "id", 99), 400);
        update(token, "blank", Map.of("nickname", "  "), 400);
        update(token, "empty", Map.of(), 400);
        update(token, "mixed", Map.of("skipProfile", true, "nickname", "A"), 400);
        for (String value : new String[]{"https://example.invalid/a.png", "data:image/png;base64,AAAA",
                photo("jpeg", 20).replace("jpeg", "png"), photo("jpeg", 1025),
                "data:image/jpeg;base64," + "A".repeat(349528)}) {
            update(token, "bad", Map.of("nickname", "A", "avatarData", value), 400);
        }
        assertTrue(me(token).required("needsProfile").asBoolean());
        mvc.perform(post("/app/me").contentType("application/json").content("{}")).andExpect(status().isUnauthorized());
    }
}
