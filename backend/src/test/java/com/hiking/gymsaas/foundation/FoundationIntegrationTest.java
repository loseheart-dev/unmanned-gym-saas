package com.hiking.gymsaas.foundation;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hiking.gymsaas.account.mapper.MerchantMapper;
import com.hiking.gymsaas.account.service.IdentityService;
import com.hiking.gymsaas.common.exception.BusinessException;
import com.hiking.gymsaas.common.exception.ErrorCode;
import com.hiking.gymsaas.common.idempotency.IdempotencyService;
import com.hiking.gymsaas.common.security.AuthRateLimiter;
import com.hiking.gymsaas.common.security.CurrentIdentity;
import com.hiking.gymsaas.common.security.Identity;
import com.hiking.gymsaas.operation.service.AuditService;
import com.hiking.gymsaas.store.model.entity.Store;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest(properties = {"APP_STUDIO_QUICK_TEST_ENABLED=false","app.studio.enabled=true","app.wechat.app-id=studio-test"}, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc(print = org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint.NONE)
@ActiveProfiles("local")
@EnabledIfEnvironmentVariable(named = "FOUNDATION_DB_URL", matches = ".+")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class FoundationIntegrationTest {
    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) { FoundationTestProperties.configure(registry); }
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired com.hiking.gymsaas.store.service.impl.BookingCalendar calendar;
    @Autowired PasswordEncoder passwords;
    @Autowired IdentityService identities;
    @Autowired com.hiking.gymsaas.common.security.JwtTokens testTokens;
    @Autowired IdempotencyService idempotency;
    @Autowired MerchantMapper merchants;
    @Autowired AuditService audit;
    @Autowired AuthRateLimiter limiter;
    @Autowired SqlSessionFactory sessions;
    @Autowired SqlSessionTemplate sql;
    @Autowired PlatformTransactionManager manager;
    @LocalServerPort int port;
    private String passwordHash;
    private String prefix;
    private long merchantA, merchantB, adminA, adminB, operator;
    private String tokenA, tokenB;
    private ProbeMapper probe;
    private static final String PASSWORD = "foundation-test-password";

    @BeforeAll void registerProbeMapper() {
        passwordHash = passwords.encode(PASSWORD);
        sessions.getConfiguration().addMapper(ProbeMapper.class);
        probe = sql.getMapper(ProbeMapper.class);
    }

    @BeforeEach void fixture() throws Exception {
        prefix = UUID.randomUUID().toString().substring(0, 12);
        merchantA = insertMerchant(prefix + "A");
        merchantB = insertMerchant(prefix + "B");
        adminA = insertAdmin(merchantA, "A", "ADMIN", "[]");
        adminB = insertAdmin(merchantB, "B", "ADMIN", "[]");
        operator = insertAdmin(merchantA, "operator", "OPERATOR", "[\"AUDIT_READ\",\"ROLE_ADMIN\",\"unknown\"]");
        tokenA = login("A");
        tokenB = login("B");
    }

    @AfterEach void clear() { SecurityContextHolder.clearContext(); }

    @Autowired com.hiking.gymsaas.booking.service.impl.OrderExpiryService expiry;
    @Autowired com.hiking.gymsaas.device.service.impl.DevEventServiceImpl deviceEvents;

    private void assertAutoEntry(String source,long order,long store,long user,long entry,long cred,
                                 String customer,String prefix) throws Exception {
        String path="/app/orders/"+order+"/open-requests";
        String events="/dev/mock/devices/"+entry+"/events";
        if (!source.equals("AUTO_CLOCK"))
            jdbc.update("UPDATE device SET mock_scenario='DELAYED_EVENT' WHERE id=?",entry);
        visitHttp("POST",path,customer,Map.of("mode","DEFAULT_ENTRY","startVisitOnSuccess",true),422,false);
        visitHttp("POST",path,customer,Map.of("scanCode",prefix+"ENTRY","startVisitOnSuccess","true"),400,false);
        var consent=Map.of("mode","SCAN","scanCode",prefix+"ENTRY","startVisitOnSuccess",true);
        var op=visitHttp("POST",path,customer,consent,202,false);
        String id=op.path("id").asText();
        String query="/app/device-operations/"+id;
        var confirm=Map.of("orderId",""+order,"operationId",id);
        if (!source.equals("AUTO_CLOCK")) {
            assertEquals("PENDING",op.path("autoEntryState").asText());
            assertTrue(visitHttp("GET",query,customer,null,200,false).path("visitId").isNull());
            visitHttp("POST","/app/visits",customer,confirm,409,false);
            assertEquals(0,count("SELECT COUNT(*) FROM visit_session WHERE store_id=?",store));
            if (source.equals("AUTO_REVOKED")) jdbc.update("UPDATE access_credential SET generation=generation+1 WHERE id=?",cred);
            if (source.equals("AUTO_DEVICE")) {
                var entryFact=Map.of("eventKey",prefix+"-entry","eventType","ENTRY","userId",""+user,
                        "orderId",""+order,"occurredAt",java.time.Instant.now().toString());
                assertEquals("PROCESSED",visitHttp("POST",events,tokenA,entryFact,202,true).path("processingStatus").asText());
            }
            var at=java.time.Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
            if (source.equals("AUTO_LATE")) at=at.minusSeconds(181);
            var receipt=Map.of("eventKey",prefix+"-ack","eventType","OPEN_RESULT","operationId",id,
                    "occurredAt",at.toString(),"result",source.equals("AUTO_FAILED") ? "FAILED" : "SUCCEEDED");
            if (source.equals("AUTO_RECOVERY")) {
                // Resume a durable receipt from a worker that stopped before consuming the operation.
                jdbc.update("""
                        INSERT INTO device_event(merchant_id,store_id,device_id,dedup_key,event_type,occurred_at,received_at,
                          payload_summary,processing_status,attempts,lease_until)
                        VALUES(?,?,?,?,'OPEN_RESULT',?,LOCALTIMESTAMP(3),
                          jsonb_build_object('mock',CAST('true' AS JSONB),'operationId',?::bigint,'result','SUCCEEDED'),
                          'PROCESSING',1,LOCALTIMESTAMP(3)-INTERVAL '1 SECOND')
                        """,merchantA,store,entry,prefix+"-ack",java.time.LocalDateTime.ofInstant(at,java.time.ZoneOffset.UTC),id);
                deviceEvents.recoverEvents();
            }
            var evidence=visitHttp("POST",events,tokenA,receipt,202,true);
            assertTrue(visitHttp("POST",events,tokenA,receipt,202,true).path("duplicate").asBoolean());
            op=visitHttp("GET",query,customer,null,200,false);
            if (source.equals("AUTO_REVOKED") || source.equals("AUTO_LATE") || source.equals("AUTO_FAILED")) {
                assertEquals("REVIEW_REQUIRED",op.path("autoEntryState").asText());
                assertTrue(op.path("visitId").isNull());
                assertEquals(0,count("SELECT COUNT(*) FROM visit_session WHERE store_id=?",store));
                if (!source.equals("AUTO_FAILED")) {
                    assertEquals("UNMATCHED",evidence.path("processingStatus").asText());
                    assertEquals(1,count("SELECT COUNT(*) FROM review_task WHERE business_key=CONCAT('DEVICE_EVENT:',?::text)",evidence.path("eventId").asText()));
                }
                return;
            }
            assertEquals(at,java.time.Instant.parse(op.path("executedAt").asText()));
        }
        assertEquals("SUCCEEDED",op.path("status").asText());
        assertEquals("STARTED",op.path("autoEntryState").asText());
        assertFalse(op.path("canConfirmEntry").asBoolean());
        String visit=op.path("visitId").asText();
        if (source.equals("AUTO_CLOCK")) {
            var quote=visitHttp("GET","/app/visits/"+visit+"/settlement",customer,null,200,false);
            assertTrue(quote.path("isEstimate").asBoolean());
            assertEquals("ESTIMATE",quote.path("baseRefundStatus").asText());
            assertEquals(983,quote.path("refundCent").asLong());
            assertEquals(0,refundCount(order));
        }
        assertEquals(visit,visitHttp("POST","/app/visits",customer,confirm,201,false).path("id").asText());
        assertEquals(1,count("SELECT COUNT(*) FROM visit_session WHERE store_id=? AND user_id=? AND entry_source=?",
                store,user,source.equals("AUTO_DEVICE") ? "DEVICE" : "OPEN_CONFIRMED"));
        assertEquals(1,count("SELECT COUNT(*) FROM business_event WHERE event_type='OPEN_CONFIRMED' AND target_id=?",visit));
        var settled=visitHttp("POST","/app/visits/"+visit+"/finish",customer,null,200,false).path("settlement");
        assertEquals(17,settled.path("baseUsageCent").asLong());
        assertEquals(983,settled.path("refundCent").asLong());
        visitHttp("POST","/app/visits/"+visit+"/finish",customer,null,200,false);
        assertEquals(1,refundCount(order));
        if (source.equals("AUTO_CLOCK")) assertSettlementChanges(visit,store,user,customer,settled);
    }

    private void assertSettlementChanges(String visit,long store,long user,String customer,JsonNode settled) throws Exception {
        String path="/admin/visits/"+visit+"/settlement";
        var bill=visitHttp("GET",path,tokenA,null,200,false);
        assertEquals(settled,bill);
        visitHttp("GET",path,tokenB,null,404,false);
        jdbc.update("""
                INSERT INTO review_task(merchant_id,store_id,user_id,visit_id,category,business_key,evidence,status,resolution,resolved_by,resolved_at)
                VALUES(?,?,?,?,'OTHER',gen_random_uuid()::text,jsonb_build_object(),'RESOLVED','已核实',?,LOCALTIMESTAMP(3))
                """,merchantA,store,user,visit,adminA);
        String review=jdbc.queryForObject("SELECT id FROM review_task WHERE visit_id=? AND status='RESOLVED'",String.class,visit);
        var adjustment=Map.of("expectedVersion",1,"reviewTaskId",review,"adjustmentCent",100,"reason","已核实调整");
        assertEquals("PAYMENT_DUE",visitHttp("POST",path+"/adjustments",tokenA,adjustment,200,false).path("status").asText());
        var paid=visitHttp("POST","/app/visits/"+visit+"/mock-overtime-payment",customer,null,200,false);
        String original=paid.at("/payment/id").asText();
        var lower=Map.of("expectedVersion",3,"reviewTaskId",review,"adjustmentCent",20,"reason","核实后下调");
        assertEquals(80,visitHttp("POST",path+"/adjustments",tokenA,lower,200,false).path("refundDueCent").asLong());
        var refund=Map.of("expectedVersion",4,"originalPaymentId",original,"amountCent",80,"reason","退超时多付");
        visitHttp("POST",path+"/refunds",tokenA,refund,200,false);
        visitHttp("POST",path+"/refunds",tokenA,refund,409,false);
        var finalBill=visitHttp("GET",path,tokenA,null,200,false);
        assertEquals(0,finalBill.path("refundDueCent").asLong());
        assertEquals(983,finalBill.path("refundCent").asLong());
        assertEquals(1,count("SELECT COUNT(*) FROM payment_record WHERE refund_of_id=? AND kind='REFUND'",original));
        assertEquals(0,visitHttp("GET","/app/payments?merchantId="+merchantB,customer,null,200,false).get("total").asLong());
        assertEquals(3,count("SELECT COUNT(*) FROM business_event WHERE event_type='SETTLEMENT_REVISED' AND target_id=?",visit));
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"LAST", "SHARED", "UNKNOWN", "ROLLBACK", "NEVER_GRANTED", "STALE", "COUNT_CARD", "MONTH_CARD"})
    void cancellationRecalculatesCredentialTarget(String scenario) throws Exception {
        long store = insertStore(merchantA);
        jdbc.update("UPDATE store SET status='OPEN' WHERE id=?", store);
        String customer = bookingCustomer();
        var start = java.time.LocalDateTime.now(java.time.ZoneOffset.UTC).plusDays(2).withNano(0);
        boolean shared = scenario.equals("SHARED");
        start = start.toLocalDate().atStartOfDay().plusHours(List.of("LAST","SHARED","UNKNOWN","ROLLBACK","NEVER_GRANTED","STALE","COUNT_CARD","MONTH_CARD").indexOf(scenario) * 4L);
        boolean byCard = scenario.endsWith("_CARD");
        long order = byCard ? cardOrder(customer, store, start.plusHours(1), scenario)
                : paidOrder(customer, store, start.plusHours(1));
        long user = jdbc.queryForObject("SELECT user_id FROM booking_order WHERE id=?", Long.class, order);
        var basis = new ArrayList<String>();
        basis.add(Long.toString(order));
        if (shared) {
            basis.add(Long.toString(paidOrder(customer, store, start)));
            basis.add(Long.toString(paidOrder(customer, store, start.plusHours(2))));
        }
        jdbc.update("INSERT INTO device(merchant_id,store_id,name,device_type,direction,provider,provider_account_ref,"
                + "provider_device_id,capabilities,mock_scenario) VALUES(?,?,'test','ACCESS','ENTRY','MOCK',?,?,jsonb_build_object(),?)",
                merchantA, store, prefix, prefix, scenario.equals("STALE") ? "DELAYED_EVENT" :
                        scenario.equals("UNKNOWN") ? "EXECUTED_TIMEOUT" : "SUCCESS");
        long device = jdbc.queryForObject("SELECT id FROM device WHERE store_id=?", Long.class, store);
        jdbc.update("INSERT INTO access_credential(merchant_id,store_id,user_id,device_id,credential_type,generation,"
                + "observed_generation,observed_status) VALUES(?,?,?,?,'QR',1,1,'ACTIVE')", merchantA, store, user, device);
        long credential = jdbc.queryForObject("SELECT id FROM access_credential WHERE device_id=?", Long.class, device);
        boolean neverGranted = scenario.equals("NEVER_GRANTED");
        if (neverGranted) {
            jdbc.update("UPDATE access_credential SET observed_generation=NULL,observed_status='NOT_GRANTED' WHERE id=?", credential);
        }
        jdbc.update("INSERT INTO credential_window(merchant_id,store_id,user_id,credential_id,generation,valid_from,valid_to,"
                + "basis_order_ids) VALUES(?,?,?,?,1,?,?,?)", merchantA, store, user, credential,
                start.plusHours(shared ? 0 : 1), start.plusHours(shared ? 3 : 2), json.writeValueAsString(basis));
        String path = "/app/orders/" + order + "/cancellation";
        String actor = customer;
        Map<String,String> input = Map.of("reason", "test cancellation");
        if (shared) {
            jdbc.update("INSERT INTO review_task(merchant_id,store_id,user_id,order_id,category,business_key,evidence) "
                    + "VALUES(?,?,?,?,'OTHER',?,jsonb_build_object())", merchantA, store, user, order, prefix);
            long task = jdbc.queryForObject("SELECT id FROM review_task WHERE business_key=?", Long.class, prefix);
            path = "/admin/orders/" + order + "/cancellation";
            actor = tokenA;
            input = Map.of("reason","test cancellation","reviewTaskId",Long.toString(task));
        }
        mvc.perform(post(path).header("Authorization", bearer(actor)).header("Idempotency-Key",prefix+"-cancel")
                .contentType("application/json").content(json.writeValueAsString(input)))
                .andExpect(status().isAccepted()).andExpect(jsonPath("$.data.status").value(neverGranted ? "CANCELLED" : "CANCEL_PENDING"));
        assertEquals(2L, jdbc.queryForObject("SELECT generation FROM access_credential WHERE id=?", Long.class, credential));
        assertEquals(neverGranted ? 1 : 0, refundCount(order));
        long slot = jdbc.queryForObject("SELECT slot_id FROM booking_order WHERE id=?",Long.class,order);
        if (scenario.equals("ROLLBACK")) {
            jdbc.update("UPDATE store_slot SET reserved_count=0 WHERE id=?",slot);
            assertThrows(BusinessException.class, expiry::resumeCancellations);
            assertEquals(0,refundCount(order));
            assertEquals("RETURN_PENDING", jdbc.queryForObject("SELECT cancel_stage FROM booking_order WHERE id=?", String.class, order));
            assertEquals("CANCEL_PENDING",jdbc.queryForObject("SELECT status FROM booking_order WHERE id=?",String.class,order));
            jdbc.update("UPDATE store_slot SET reserved_count=1 WHERE id=?",slot);
        }
        if (scenario.equals("UNKNOWN")) {
            jdbc.update("UPDATE booking_order SET cancel_requested_at=LOCALTIMESTAMP(3)-INTERVAL '6 MINUTE' WHERE id=?", order);
        }
        if (scenario.equals("STALE")) {
            jdbc.update("UPDATE device_operation SET status='SUCCEEDED',executed_at=LOCALTIMESTAMP(3) WHERE order_id=?", order);
            jdbc.update("UPDATE access_credential SET observed_status='REVOKED',observed_generation=1 WHERE id=?", credential);
            expiry.resumeCancellations();
            assertEquals(0, refundCount(order));
            assertEquals("CANCEL_PENDING",jdbc.queryForObject("SELECT status FROM booking_order WHERE id=?",String.class,order));
            jdbc.update("UPDATE access_credential SET observed_generation=2 WHERE id=?", credential);
        }
        expiry.resumeCancellations();
        expiry.resumeCancellations();
        boolean unknown = scenario.equals("UNKNOWN");
        if (unknown) {
            assertEquals("UNKNOWN", jdbc.queryForObject("SELECT status FROM device_operation WHERE order_id=?", String.class, order));
            assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM review_task WHERE order_id=? AND category='REVOKE_UNKNOWN'", Integer.class, order));
        }
        assertEquals(unknown ? "CANCEL_PENDING" : "CANCELLED",
                jdbc.queryForObject("SELECT status FROM booking_order WHERE id=?",String.class,order));
        assertEquals(unknown ? 1 : 0, jdbc.queryForObject("SELECT reserved_count FROM store_slot WHERE id=?",Integer.class,slot));
        assertEquals(unknown || byCard ? 0 : 1, refundCount(order));
        if (byCard) {
            visitHttp("POST", path, customer, input, 202, false);
            boolean countCard = scenario.equals("COUNT_CARD");
            assertEquals(1, count("SELECT COUNT(*) FROM card_ledger WHERE order_id=? AND reversal_of_id IS NOT NULL AND kind=?",
                    order, countCard ? "RETURN" : "RELEASE"));
            assertEquals(countCard ? 2 : null, jdbc.queryForObject("SELECT c.remaining_count FROM member_card c "
                    + "JOIN booking_order o ON o.member_card_id=c.id WHERE o.id=?", Integer.class, order));
        }
        assertEquals(neverGranted ? "NOT_GRANTED" : shared || unknown ? "ACTIVE" : "REVOKED",
                jdbc.queryForObject("SELECT observed_status FROM access_credential WHERE id=?",String.class,credential));
        if (shared) {
            assertEquals(List.of(start,start.plusHours(2).minusMinutes(5)), jdbc.queryForList(
                    "SELECT valid_from FROM credential_window WHERE credential_id=? AND generation=2 ORDER BY valid_from",
                    java.time.LocalDateTime.class,credential));
            assertEquals(List.of(start.plusHours(1),start.plusHours(3)),jdbc.queryForList(
                    "SELECT valid_to FROM credential_window WHERE credential_id=? AND generation=2 ORDER BY valid_from",
                    java.time.LocalDateTime.class,credential));
            assertEquals("RESOLVED",jdbc.queryForObject("SELECT status FROM review_task WHERE business_key=?",String.class,prefix));
        }
    }

    private long cardOrder(String customer, long store, java.time.LocalDateTime start, String type) throws Exception {
        jdbc.update("INSERT INTO card_product(merchant_id,name,card_type,total_count,price_cent) VALUES(?,?,?,?,1000)",
                merchantA, prefix, type, type.equals("COUNT_CARD") ? 2 : null);
        String product = jdbc.queryForObject("SELECT id FROM card_product WHERE merchant_id=? AND name=?",
                String.class, merchantA, prefix);
        String card = visitHttp("POST", "/app/member-cards", customer, Map.of("productId", product), 201, false)
                .path("id").asText();
        visitHttp("POST", "/app/member-cards/" + card + "/mock-payment", customer, Map.of(), 200, false);
        jdbc.update("INSERT INTO store_slot(merchant_id,store_id,start_at,end_at,capacity,price_cent) VALUES(?,?,?,?,10,1000)",
                merchantA, store, start, start.plusHours(1));
        String slot = jdbc.queryForObject("SELECT id FROM store_slot WHERE store_id=? AND start_at=?", String.class, store, start);
        long order = visitHttp("POST", "/app/orders", customer,
                Map.of("slotId", slot, "benefitType", type, "memberCardId", card), 201, false).path("id").asLong();
        visitHttp("POST", "/app/orders/" + order + "/benefit-confirmation", customer, Map.of(), 200, false);
        return order;
    }

    private long paidOrder(String customer,long store,java.time.LocalDateTime start) throws Exception {
        return paidOrder(customer,store,start,false);
    }

    private long paidOrder(String customer,long store,java.time.LocalDateTime start,boolean wallet) throws Exception {
        jdbc.update("INSERT INTO store_slot(merchant_id,store_id,start_at,end_at,capacity,price_cent) VALUES(?,?,?,?,10,1000)",
                merchantA,store,start,start.plusHours(1));
        long slot=jdbc.queryForObject("SELECT id FROM store_slot WHERE store_id=? AND start_at=?",Long.class,store,start);
        var response=mvc.perform(post("/app/orders").header("Authorization",bearer(customer))
                .header("Idempotency-Key",prefix+"-book-"+slot).contentType("application/json")
                .content(json.writeValueAsString(Map.of("slotId",Long.toString(slot),"benefitType","TIME_FEE"))))
                .andExpect(status().isCreated()).andReturn().getResponse();
        long order=json.readTree(response.getContentAsString()).at("/data/id").asLong();
        if (wallet) {
            long user=jdbc.queryForObject("SELECT user_id FROM booking_order WHERE id=?",Long.class,order);
            mvc.perform(post("/app/orders/"+order+"/mock-payment").header("Authorization",bearer(customer))
                    .header("Idempotency-Key",prefix+"-insufficient").contentType("application/json").content(json.writeValueAsString(Map.of("channel","WALLET"))))
                    .andExpect(status().isConflict());
            assertEquals(0,count("SELECT COUNT(*) FROM payment_record WHERE order_id=?",order));
            jdbc.update("INSERT INTO wallet_account(user_id,balance_cent) VALUES(?,3000) ON CONFLICT(user_id) DO UPDATE SET balance_cent=3000",user);
        }
        mvc.perform(post("/app/orders/"+order+"/mock-payment").header("Authorization",bearer(customer))
                .header("Idempotency-Key",prefix+"-pay-"+slot).contentType("application/json").content(wallet ? json.writeValueAsString(Map.of("channel","WALLET")) : "{}")).andExpect(status().isOk());
        return order;
    }

    private int refundCount(long order) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM payment_record WHERE order_id=? AND kind='REFUND'",Integer.class,order);
    }

    private JsonNode visitHttp(String method, String path, String token, Map<String, ?> body,
                               int expected, boolean devKey) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1" + path))
                .header("Authorization", bearer(token)).header("Idempotency-Key", UUID.randomUUID().toString());
        if (devKey) request.header("X-Dev-Key", FoundationTestProperties.DEV_KEY);
        if (method.equals("GET")) request.GET();
        else request.header("Content-Type", "application/json").POST(body == null
                ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        var result = HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(expected, result.statusCode(), path);
        return json.readTree(result.body()).path("data");
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"SELF_CONFIRM","DEVICE","RECOVERY","CONTIGUOUS","MINUTE_REFUND","WALLET","FIXED","SPLIT",
            "AUTO_CLOCK","AUTO_DELAYED","AUTO_LATE","AUTO_REVOKED","AUTO_FAILED","AUTO_DEVICE","AUTO_RECOVERY"})
    void mockVisitContract(String source) throws Exception {
        long store = insertStore(merchantA);
        jdbc.update("UPDATE store SET status='OPEN' WHERE id=?", store);
        boolean deviceEntry = !source.equals("SELF_CONFIRM");
        String customer=bookingCustomer();
        var start = java.time.LocalDateTime.now(java.time.ZoneOffset.UTC).withNano(0).plusDays(2);
        long first = paidOrder(customer,store,start,source.equals("WALLET"));
        long second = paidOrder(customer,store,start.plusHours(1));
        long user = jdbc.queryForObject("SELECT user_id FROM booking_order WHERE id=?", Long.class, first);
        var activeStart = java.time.LocalDateTime.now(java.time.ZoneOffset.UTC).withNano(0).minusMinutes(2);
        for (long order : List.of(first, second)) {
            var slotStart = order == first ? activeStart : activeStart.plusHours(1);
            jdbc.update("UPDATE store_slot s SET start_at=?,end_at=? FROM booking_order b WHERE b.slot_id=s.id AND b.id=?",
                    slotStart,slotStart.plusHours(1),order);
            jdbc.update("UPDATE booking_order SET start_at=?,end_at=?,pay_deadline=? WHERE id=?",slotStart,slotStart.plusHours(1),slotStart,order);
        }
        for (var direction : List.of("ENTRY","EXIT")) {
            jdbc.update("INSERT INTO device(merchant_id,store_id,name,device_type,direction,provider,provider_account_ref,"
                    + "provider_device_id,scan_code,capabilities) VALUES(?,?,'mock','ACCESS',?,'MOCK',?,?,?,jsonb_build_object('remoteOpen',true))",
                    merchantA,store,direction,prefix,direction,prefix+direction);
        }
        for (String kind : List.of("LIGHT","CAMERA")) {
            jdbc.update("INSERT INTO device(merchant_id,store_id,name,device_type,direction,provider,provider_account_ref,provider_device_id,capabilities) VALUES(?,?,?,?,'ENVIRONMENT','MOCK',?,?,jsonb_build_object())",merchantA,store,kind,kind,prefix,kind);
        }
        if (source.equals("MINUTE_REFUND")) jdbc.update("UPDATE store SET quiet_seconds=180,light_off_delay_seconds=120,message_health='HEALTHY',last_human_alarm_at=LOCALTIMESTAMP(3)-INTERVAL '20 MINUTE',last_message_observed_at=LOCALTIMESTAMP(3) WHERE id=?",store);
        long entry = jdbc.queryForObject("SELECT id FROM device WHERE scan_code=?",Long.class,prefix+"ENTRY");
        long exit = jdbc.queryForObject("SELECT id FROM device WHERE scan_code=?",Long.class,prefix+"EXIT");
        jdbc.update("UPDATE device SET online_status='ONLINE' WHERE store_id=?",store);
        visitHttp("POST","/app/orders/"+first+"/open-requests",customer,Map.of("scanCode",prefix+"ENTRY"),409,false);
        jdbc.update("INSERT INTO access_credential(merchant_id,store_id,user_id,device_id,credential_type,generation,observed_generation,observed_status) VALUES(?,?,?,?,'QR',1,1,'ACTIVE')",merchantA,store,user,entry);
        long cred=jdbc.queryForObject("SELECT id FROM access_credential WHERE device_id=?",Long.class,entry);
        jdbc.update("INSERT INTO credential_window(merchant_id,store_id,user_id,credential_id,generation,valid_from,valid_to,basis_order_ids) VALUES(?,?,?,?,1,?,?,jsonb_build_array(?::text,?::text))",merchantA,store,user,cred,activeStart.minusMinutes(5),activeStart.plusHours(2),Long.toString(first),Long.toString(second));
        if (source.equals("FIXED")) jdbc.update("UPDATE booking_order SET rule_snapshot=(rule_snapshot - 'basePricingMode') WHERE id=?",first);
        if (source.equals("MINUTE_REFUND")) {
            String path="/app/orders/"+first+"/open-requests";
            var scan=Map.of("scanCode",prefix+"ENTRY");
            jdbc.update("UPDATE booking_order SET start_at=LOCALTIMESTAMP(3)+INTERVAL '6 MINUTE' WHERE id=?",first);
            visitHttp("POST",path,customer,scan,409,false);
            jdbc.update("UPDATE booking_order SET start_at=LOCALTIMESTAMP(3)+INTERVAL '5 MINUTE' WHERE id=?",first);
            jdbc.update("UPDATE access_credential SET generation=2 WHERE id=?",cred);
            visitHttp("POST",path,customer,scan,409,false);
            jdbc.update("UPDATE access_credential SET generation=1 WHERE id=?",cred);
            visitHttp("POST",path,customer,scan,202,false);
            jdbc.update("UPDATE booking_order SET start_at=? WHERE id=?",activeStart,first);
        }
        if (source.equals("SPLIT")) {
            jdbc.update("UPDATE payment_record SET amount_cent=200 WHERE order_id=?",first);
            jdbc.update("INSERT INTO payment_record(merchant_id,user_id,payment_no,order_id,business_key,kind,channel,amount_cent,status,completed_at) VALUES(?,?,gen_random_uuid()::text,?,gen_random_uuid()::text,'RECEIPT','MOCK',800,'SUCCEEDED',LOCALTIMESTAMP(3))",merchantA,user,first);
        }
        if (source.startsWith("AUTO_")) {
            assertAutoEntry(source,first,store,user,entry,cred,customer,prefix);
            return;
        }
        var open = visitHttp("POST","/app/orders/"+first+"/open-requests",customer,Map.of("scanCode",prefix+"ENTRY"),202,false);
        assertEquals("SUCCEEDED",open.path("status").asText());
        assertEquals("NOT_REQUESTED",open.path("autoEntryState").asText());
        assertEquals(0,count("SELECT COUNT(*) FROM visit_session WHERE store_id=?",store));
        var confirm = Map.of("orderId",""+first,"operationId",open.path("id").asText());
        var entryEvent = Map.of("eventType","ENTRY","eventKey",prefix+"-entry","occurredAt",java.time.Instant.now().toString(),
                "userId",""+user,"orderId",""+first);
        String eventPath = "/dev/mock/devices/"+entry+"/events";
        if (deviceEntry) {
            visitHttp("POST",eventPath,tokenA,entryEvent,401,false);
            var exec = Executors.newFixedThreadPool(2);
            try {
                var startGate = new CountDownLatch(1);
                Callable<JsonNode> send = () -> { startGate.await(); return visitHttp("POST",eventPath,tokenA,entryEvent,202,true); };
                var a = exec.submit(send); var b = exec.submit(send); startGate.countDown();
                var one=a.get(); var two=b.get();
                assertEquals(one.path("eventId"),two.path("eventId"));
                assertNotEquals(one.path("duplicate"),two.path("duplicate"));
                assertEquals("PROCESSED",one.path("processingStatus").asText());
            } finally { exec.shutdownNow(); }
        } else {
            var one=visitHttp("POST","/app/visits",customer,confirm,201,false);
            assertEquals(one.path("id"),visitHttp("POST","/app/visits",customer,confirm,201,false).path("id"));
        }
        var current=visitHttp("GET","/app/visits/current?storeId="+store,customer,null,200,false).path("visit");
        assertEquals(deviceEntry ? "DEVICE" : source,current.path("entrySource").asText());
        String id=current.path("id").asText();
        if (source.equals("SELF_CONFIRM")) {
            long fourth = paidOrder(customer, store, activeStart.plusHours(3));
            String visitPath = "/app/visits/" + id;
            assertEquals(second, visitHttp("GET", visitPath, customer, null, 200, false).path("lastOrderId").asLong());
            long third = paidOrder(customer, store, activeStart.plusHours(2));
            var extended = visitHttp("GET", visitPath, customer, null, 200, false);
            assertEquals(fourth, extended.path("lastOrderId").asLong());
            assertEquals(activeStart.plusHours(4), java.time.OffsetDateTime.parse(
                    extended.path("authorizedEndAt").asText()).withOffsetSameInstant(java.time.ZoneOffset.UTC).toLocalDateTime());
            assertEquals(1, count("SELECT COUNT(*) FROM visit_order WHERE visit_id=?", id));
            visitHttp("POST", "/app/orders/"+third+"/cancellation", customer, Map.of("reason","行程调整"), 202, false);
            var shortened = visitHttp("GET", visitPath, customer, null, 200, false);
            assertEquals(current.path("authorizedEndAt"), shortened.path("authorizedEndAt"));
            assertEquals(second, shortened.path("lastOrderId").asLong());
            assertEquals(1, count("SELECT COUNT(*) FROM booking_order WHERE id=? AND status='RESERVED'", fourth));
        }
        assertEquals(1,count("SELECT COUNT(*) FROM device_operation WHERE store_id=? AND action='LIGHT_ON'",store));
        deviceEvents.recoverEvents();
        assertEquals(1,count("SELECT COUNT(*) FROM device_operation WHERE store_id=? AND action='LIGHT_ON' AND status='SUCCEEDED'",store));
        if (!deviceEntry) {
            var corrected = new java.util.HashMap<>(entryEvent);
            corrected.put("occurredAt",java.time.Instant.now().minusSeconds(4).toString());
            var receipt = visitHttp("POST",eventPath,tokenA,corrected,202,true);
            assertEquals("PROCESSED",receipt.path("processingStatus").asText());
            assertEquals(1,count("SELECT COUNT(*) FROM business_event WHERE target_id=? AND device_event_id=? AND event_type='ENTRY_TIME_CORRECTED'",id,receipt.path("eventId").asText()));
            assertEquals(1,count("SELECT COUNT(*) FROM visit_session v JOIN visit_order o ON o.visit_id=v.id JOIN device_event e ON e.id=? WHERE v.id=? AND v.entry_source='DEVICE' AND v.entry_at=e.occurred_at AND o.used_from=v.entry_at",receipt.path("eventId").asText(),id));
        }
        visitHttp("GET","/admin/visits/"+id,tokenA,null,200,false);
        visitHttp("GET","/admin/visits/"+id,tokenB,null,404,false);
        String atEntry=jdbc.queryForObject("SELECT status FROM booking_order WHERE id=?",String.class,first);
        if (deviceEntry) {
            String exitPath = "/dev/mock/devices/"+exit+"/events";
            if (source.equals("CONTIGUOUS")) {
                // Advance the synthetic slot boundary within this visit.
                var boundary = jdbc.queryForObject("SELECT LOCALTIMESTAMP(3) - INTERVAL '1 second'",java.time.LocalDateTime.class);
                jdbc.update("UPDATE booking_order SET end_at=? WHERE id=?",boundary,first);
                jdbc.update("UPDATE booking_order SET start_at=?,pay_deadline=? WHERE id=?",boundary,boundary,second);
                var exitSecond = Map.of("eventType","EXIT","eventKey",prefix+"-end","occurredAt",java.time.Instant.now().toString(),
                        "userId",""+user,"orderId",""+second);
                assertEquals("PROCESSED",visitHttp("POST",exitPath,tokenA,exitSecond,202,true).path("processingStatus").asText());
                assertEquals(2,count("SELECT COUNT(*) FROM visit_order WHERE visit_id=? AND used_to IS NOT NULL",id));
                assertEquals(2,count("SELECT COUNT(*) FROM booking_order WHERE id IN (?,?) AND status='FINISHED'",first,second));
                return;
            }
            var exitEvent=Map.of("eventType","EXIT","eventKey",prefix+"-exit","occurredAt",java.time.Instant.now().toString(),
                    "userId",""+user,"orderId",""+first);
            if (source.equals("DEVICE")) {
                var late = new java.util.HashMap<>(exitEvent);
                late.put("occurredAt",java.time.Instant.now().minusSeconds(180).toString());
                late.put("eventKey",prefix+"-late");
                var evidence = visitHttp("POST",exitPath,tokenA,late,202,true);
                assertEquals("UNMATCHED",evidence.path("processingStatus").asText());
                assertEquals(1,count("SELECT COUNT(*) FROM review_task WHERE business_key=CONCAT('DEVICE_EVENT:',?::text)",evidence.path("eventId").asText()));
                assertEquals(1,count("SELECT COUNT(*) FROM visit_session WHERE id=? AND status='IN_STORE'",id));
            }
            if (source.equals("RECOVERY")) {
                // A failed capacity projection must leave both the original visit and the inbox fact recoverable.
                jdbc.update("UPDATE booking_order SET capacity_held=FALSE WHERE id=?",first);
                try {
                    visitHttp("POST","/dev/mock/devices/"+exit+"/events",tokenA,exitEvent,202,true);
                } finally {
                    assertAll(
                        () -> assertEquals(1,count("SELECT COUNT(*) FROM visit_session WHERE id=? AND status='IN_STORE'",id)),
                        () -> assertEquals(0,count("SELECT COUNT(*) FROM settlement_revision r JOIN visit_settlement s ON s.id=r.settlement_id WHERE s.visit_id=?",id)),
                        () -> assertEquals(1,count("SELECT COUNT(*) FROM device_event WHERE device_id=? AND dedup_key=?",exit,prefix+"-exit"),"durable inbox")
                    );
                }
                jdbc.update("UPDATE booking_order SET capacity_held=TRUE WHERE id=?",first);
                long event=jdbc.queryForObject("SELECT id FROM device_event WHERE device_id=? AND dedup_key=?",Long.class,exit,prefix+"-exit");
                assertEquals(1,count("SELECT COUNT(*) FROM device_event WHERE id=? AND processing_status='FAILED' AND attempts=1",event));
                // A worker stopped after claiming this event; another worker may reclaim its expired lease.
                jdbc.update("UPDATE device_event SET processing_status='PROCESSING',lease_until=LOCALTIMESTAMP(3)-INTERVAL '1 SECOND' WHERE id=?",event);
                deviceEvents.recoverEvents();
                deviceEvents.recoverEvents();
                assertEquals(1,count("SELECT COUNT(*) FROM device_event WHERE id=? AND processing_status='PROCESSED' AND attempts=2",event));
                assertEquals(1,count("SELECT COUNT(*) FROM payment_record WHERE order_id=? AND kind='REFUND' AND refund_of_id IS NOT NULL",first));
                assertEquals(1,count("SELECT COUNT(*) FROM visit_session WHERE id=? AND status='LEFT' AND exit_source='DEVICE'",id));
                assertEquals(1,count("SELECT COUNT(*) FROM settlement_revision r JOIN visit_settlement s ON s.id=r.settlement_id WHERE s.visit_id=?",id));
            }
            visitHttp("POST","/dev/mock/devices/"+exit+"/events",tokenA,exitEvent,202,true);
        }
        var finish=visitHttp("POST","/app/visits/"+id+"/finish",customer,null,200,false);
        var repeat=visitHttp("POST","/app/visits/"+id+"/finish",customer,null,200,false);
        if (source.equals("WALLET")) {
            assertEquals("REFUNDED",finish.at("/settlement/baseRefundStatus").asText());
            assertEquals(2,count("SELECT COUNT(*) FROM wallet_ledger WHERE order_id=?",first));
            assertEquals(1,count("SELECT COUNT(*) FROM payment_record WHERE order_id=? AND kind='REFUND' AND channel='WALLET'",first));
            assertEquals(3000-finish.at("/settlement/baseUsageCent").asLong(),jdbc.queryForObject("SELECT balance_cent FROM wallet_account WHERE user_id=?",Long.class,user));
        }
        if (source.equals("FIXED")) {
            assertEquals("FIXED_SLOT",finish.at("/settlement/basePricingMode").asText());
            assertEquals(0,refundCount(first));
        }
        if (source.equals("SPLIT")) {
            assertEquals(2,refundCount(first));
            assertEquals(200,jdbc.queryForObject("SELECT amount_cent FROM payment_record WHERE order_id=? AND kind='REFUND' ORDER BY refund_of_id LIMIT 1",Long.class,first));
        }
        if (source.equals("MINUTE_REFUND")) {
            assertAll(
                () -> assertEquals("ACTUAL_MINUTE_V1",finish.at("/settlement/basePricingMode").asText(),"new cash order pricing mode"),
                () -> assertTrue(finish.at("/settlement/refundCent").asLong() > 0,"short visit should have a base fee refund"),
                () -> assertEquals(1,finish.at("/settlement/baseOrderCharges").size(),"used cash order allocation"),
                () -> assertEquals(1,count("SELECT COUNT(*) FROM payment_record WHERE order_id=? AND kind='REFUND' AND refund_of_id IS NOT NULL",first),"one refund after repeated finish")
            );
        }
        assertAll(
            () -> assertEquals("IN_USE",atEntry,"entry order state"),
            () -> assertEquals(""+second,current.path("lastOrderId").asText(),"continuous window last order"),
            () -> assertEquals("LEFT",finish.at("/visit/status").asText()),
            () -> assertEquals("SETTLED",repeat.at("/settlement/status").asText()),
            () -> assertEquals(1,count("SELECT COUNT(*) FROM visit_order WHERE visit_id=? AND order_id=? AND used_to IS NOT NULL",id,first),"visit coverage"),
            () -> assertEquals(1,count("SELECT COUNT(*) FROM settlement_revision r JOIN visit_settlement s ON s.id=r.settlement_id WHERE s.visit_id=?",id)),
            () -> assertEquals("FINISHED",jdbc.queryForObject("SELECT status FROM booking_order WHERE id=?",String.class,first)),
            () -> assertEquals(1,count("SELECT COUNT(*) FROM booking_order o JOIN store_slot s ON s.id=o.slot_id WHERE o.id=? AND o.capacity_held=TRUE AND s.reserved_count=1",first)),
            () -> assertEquals("RESERVED",jdbc.queryForObject("SELECT status FROM booking_order WHERE id=?",String.class,second)),
            () -> assertEquals(1,finish.at("/visit/usedOrderIds").size(),"only this visit's used orders")
        );
        assertEquals(1,count("SELECT COUNT(*) FROM device_operation WHERE credential_id=? AND generation=2 AND request_summary->>'source'='VISIT_FINISH'",cred));
        assertEquals(1,count("SELECT COUNT(*) FROM credential_window WHERE credential_id=? AND generation=2 AND basis_order_ids @> jsonb_build_array(?::text) AND NOT basis_order_ids @> jsonb_build_array(?::text)",cred,""+second,""+first));
        if (source.equals("MINUTE_REFUND")) {
            assertEquals(1,count("SELECT COUNT(*) FROM device_operation WHERE store_id=? AND action='LIGHT_OFF' AND next_attempt_at>=created_at+INTERVAL '299 SECOND'",store));
            jdbc.update("UPDATE store SET last_human_alarm_at=LOCALTIMESTAMP(3) WHERE id=?",store);
            jdbc.update("UPDATE device_operation SET next_attempt_at=LOCALTIMESTAMP(3) WHERE store_id=? AND action='LIGHT_OFF'",store);
            deviceEvents.recoverEvents();
            assertEquals(1,count("SELECT COUNT(*) FROM device_operation WHERE store_id=? AND action='LIGHT_OFF' AND status='SUPERSEDED'",store));
        } else assertEquals(0,count("SELECT COUNT(*) FROM device_operation WHERE store_id=? AND action='LIGHT_OFF'",store));
        var cancellation=visitHttp("POST","/app/orders/"+second+"/cancellation",customer,Map.of("reason","future slot unused"),202,false);
        assertEquals("CANCEL_PENDING",cancellation.path("status").asText());
        expiry.resumeCancellations();
        assertEquals(1,count("SELECT COUNT(*) FROM booking_order WHERE id=? AND status='CANCELLED'",second));
    }

    @Test
    void legacyVisitWithoutUsageEvidenceLeavesForReview() throws Exception {
        long store = insertStore(merchantA);
        jdbc.update("UPDATE store SET status='OPEN' WHERE id=?",store);
        String customer = bookingCustomer();
        var start = java.time.LocalDateTime.now(java.time.ZoneOffset.UTC).withNano(0).plusDays(3);
        long order = paidOrder(customer,store,start);
        jdbc.update("""
            INSERT INTO visit_session(merchant_id,store_id,user_id,visit_no,entry_at,entry_source,authorized_end_at,last_order_id)
            SELECT merchant_id,store_id,user_id,?,LOCALTIMESTAMP(3),'SELF_CONFIRM',end_at,id FROM booking_order WHERE id=?
            """,prefix,order);
        long visit = jdbc.queryForObject("SELECT id FROM visit_session WHERE visit_no=?",Long.class,prefix);
        var result = visitHttp("POST","/app/visits/"+visit+"/finish",customer,null,200,false);
        assertEquals("LEFT",result.at("/visit/status").asText());
        assertEquals("REVIEW_REQUIRED",result.at("/settlement/status").asText());
        assertEquals(1,count("SELECT COUNT(*) FROM review_task WHERE visit_id=? AND status='OPEN'",visit));
        assertEquals(0,count("SELECT COUNT(*) FROM visit_order WHERE visit_id=?",visit));
        assertEquals(1,count("SELECT COUNT(*) FROM booking_order WHERE id=? AND status='RESERVED'",order));
    }

    @Test
    void bookingEnforcesWindowAndReadsCurrentEligibility() throws Exception {
        long store = insertStore(merchantA);
        jdbc.update("UPDATE store SET status='OPEN' WHERE id=?", store);
        String customer = bookingCustomer();
        var cutoff = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).plusDays(6).atTime(16, 0);
        long order = 0;
        for (var start : List.of(cutoff.minusHours(3), cutoff)) {
            boolean inWindow = start.isBefore(cutoff);
            jdbc.update("INSERT INTO store_slot(merchant_id,store_id,start_at,end_at,capacity,price_cent)"
                    + " VALUES(?,?,?,?,10,1000)", merchantA, store, start, start.plusHours(1));
            long slot = jdbc.queryForObject("SELECT id FROM store_slot WHERE store_id=? AND start_at=?",
                    Long.class, store, start);
            var response = mvc.perform(post("/app/orders").header("Authorization", bearer(customer))
                    .header("Idempotency-Key", prefix + "-" + slot).contentType("application/json")
                    .content(json.writeValueAsString(Map.of("slotId", Long.toString(slot), "benefitType", "TIME_FEE"))))
                    .andExpect(status().is(inWindow ? 201 : 409)).andReturn().getResponse();
            var body = json.readTree(response.getContentAsString());
            if (inWindow) order = body.at("/data/id").asLong();
            else assertEquals("SLOT_UNAVAILABLE", body.path("code").asText());
        }
        long user = jdbc.queryForObject("SELECT user_id FROM booking_order WHERE id=?", Long.class, order);
        jdbc.update("INSERT INTO visit_session(merchant_id,store_id,user_id,visit_no,entry_at,entry_source,"
                + "authorized_end_at,last_order_id) VALUES(?,?,?,?,LOCALTIMESTAMP(3),'DEVICE',"
                + "LOCALTIMESTAMP(3)+INTERVAL '1 HOUR',?)", merchantA, store, user, prefix, order);
        long visit = jdbc.queryForObject("SELECT id FROM visit_session WHERE visit_no=?", Long.class, prefix);
        jdbc.update("INSERT INTO visit_settlement(merchant_id,store_id,user_id,visit_id,calculation_snapshot) "
                + "VALUES(?,?,?,?,jsonb_build_object())", merchantA, store, user, visit);
        var mapper = sql.getMapper(com.hiking.gymsaas.booking.mapper.BookingMapper.class);
        var before = new org.springframework.transaction.support.TransactionTemplate(manager);
        var writer = new org.springframework.transaction.support.TransactionTemplate(manager);
        writer.setPropagationBehavior(org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        before.executeWithoutResult(tx -> {
            assertNotNull(mapper.storeForRead(store));
            writer.executeWithoutResult(other -> {
                jdbc.update("UPDATE merchant SET status='DISABLED' WHERE id=?", merchantA);
                jdbc.update("UPDATE visit_settlement SET status='PAYMENT_DUE' WHERE visit_id=?", visit);
            });
            assertEquals("DISABLED", mapper.merchant(merchantA).status());
            assertNotNull(mapper.outstandingPayment(merchantA, user));
        });
    }

    @Test
    void storeProfileReplayRequiresTheOriginalIfMatch() throws Exception {
        String path = "/admin/stores/" + insertStore(merchantA);
        String version = mvc.perform(get(path).header("Authorization", bearer(tokenA)))
                .andExpect(status().isOk()).andReturn().getResponse().getHeader("ETag");
        String body = "{\"name\":\"renamed\",\"reason\":\"test\"}";
        for (int expected : new int[] {200, 200, 428, 409}) {
            var request = patch(path).header("Authorization", bearer(tokenA))
                    .header("Idempotency-Key", prefix + "-store-profile")
                    .contentType("application/json").content(body);
            if (expected != 428) request.header("If-Match", expected == 409 ? "\"different\"" : version);
            mvc.perform(request).andExpect(status().is(expected));
        }
    }

    @Test
    void calendarRefillsSevenDaysAcrossMidnightWithoutOverwritingManualClosures() {
        long store = insertStore(merchantA);
        jdbc.update("""
            UPDATE store SET status='OPEN',open_time='22:00',close_time='02:00',ends_next_day=TRUE,
            slot_minutes=15,slot_price_cent=750 WHERE id=?
            """,store);
        var day=java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).plusDays(6);
        var from=day.atStartOfDay().minusHours(8);
        var to=from.plusDays(1);
        calendar.refill();
        jdbc.update("UPDATE store_slot SET price_cent=625,status='CLOSED' WHERE store_id=? AND start_at=?",store,from);
        calendar.refill();
        assertEquals(16,count("""
            SELECT COUNT(*) FROM store_slot WHERE store_id=? AND start_at>=? AND start_at<?
            AND end_at-start_at=INTERVAL '15 minutes'
            """,store,from,to));
        assertEquals(1,count("SELECT COUNT(*) FROM store_slot WHERE store_id=? AND price_cent=625 AND status='CLOSED'",store));
        assertEquals(0,count("SELECT COUNT(*) FROM store_slot WHERE store_id=? AND start_at>=?",store,to));
    }

    @Test
    void previewProtectsSoldSlotsFreezesEveryRuleAndReplacesOnlyTheUnsoldGrid() throws Exception {
        long store = insertStore(merchantA);
        String path = "/admin/stores/" + store;
        jdbc.update("UPDATE store SET status='OPEN' WHERE id=?",store);
        var day = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).plusDays(2);
        var start = day.atStartOfDay();
        jdbc.update("""
            INSERT INTO store_slot(merchant_id,store_id,start_at,end_at,capacity,price_cent,reserved_count)
            VALUES(?,?,?,?,10,1000,1)
            """,merchantA,store,start,start.plusHours(1));
        var body = json.createObjectNode().put("openTime","08:00:00").put("closeTime","22:00:00")
                .put("is24h",false).put("endsNextDay",false).put("capacity",10)
                .put("slotMinutes",30).put("slotPriceCent",900).put("overtimePriceCent",50)
                .put("overtimeCapCent",1950).put("entryGraceMinutes",0).put("exitGraceMinutes",8)
                .put("noShowPenalty",7).put("noShowLimit",2).put("inactivityMinutes",9)
                .put("quietSeconds",4).put("lightOffDelaySeconds",2).put("reason","按半小时预约");
        var preview=post(path+"/rule-preview").header("Authorization",bearer(tokenA)).contentType("application/json");
        mvc.perform(preview.content(body.toString())).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.canApply").value(false));
        jdbc.update("UPDATE store_slot SET reserved_count=0 WHERE store_id=?",store);
        mvc.perform(preview.content(body.deepCopy().put("slotMinutes",25).toString())).andExpect(status().isBadRequest());
        mvc.perform(preview.content(body.deepCopy().put("exitGraceMinutes",61).toString())).andExpect(status().isBadRequest());
        var approved=mvc.perform(preview.content(body.toString())).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.canApply").value(true)).andReturn().getResponse();
        body.put("previewHash",json.readTree(approved.getContentAsString()).at("/data/previewHash").asText());
        var version=mvc.perform(get(path).header("Authorization",bearer(tokenA)))
                .andExpect(status().isOk()).andReturn().getResponse().getHeader("ETag");
        mvc.perform(put(path+"/rules").header("Authorization",bearer(tokenA))
                .header("If-Match",version).header("Idempotency-Key",prefix+"-changed")
                .contentType("application/json").content(body.deepCopy().put("noShowPenalty",9).toString()))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PREVIEW_STALE"));
        mvc.perform(put(path+"/rules").header("Authorization",bearer(tokenA))
                .header("If-Match",version).header("Idempotency-Key",prefix+"-apply")
                .contentType("application/json").content(body.toString())).andExpect(status().isOk());
        var detail=mvc.perform(get(path).header("Authorization",bearer(tokenA))).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.quietSeconds").value(4))
                .andExpect(jsonPath("$.data.lightOffDelaySeconds").value(2))
                .andExpect(jsonPath("$.data.inactivityMinutes").value(9))
                .andExpect(jsonPath("$.data.noShowLimit").value(2)).andReturn().getResponse();
        assertNotEquals(version,detail.getHeader("ETag"));
        mvc.perform(get("/app/stores/"+store)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.slotMinutes").value(30))
                .andExpect(jsonPath("$.data.entryGraceMinutes").value(0))
                .andExpect(jsonPath("$.data.exitGraceMinutes").value(8));
        mvc.perform(get("/app/stores/"+store+"/slots?date="+day)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(28))
                .andExpect(jsonPath("$.data.items[0].priceCent").value(900));
        assertEquals(1,count("SELECT count(*) FROM store_slot WHERE store_id=? AND closed_by_rule AND status='CLOSED'",store));
        assertEquals(0,count("""
            SELECT count(*) FROM store_slot a JOIN store_slot b ON b.store_id=a.store_id AND b.id>a.id
            WHERE a.store_id=? AND b.start_at<a.end_at AND b.end_at>a.start_at AND a.status='OPEN' AND b.status='OPEN'
            """,store));
    }

    @Test
    void rulesRestoreOnlyAutomaticallyClosedSlotsAndKeepLongPrices() throws Exception {
        long store = insertStore(merchantA);
        String path = "/admin/stores/" + store;
        var day = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).plusDays(2);
        var automatic = day.atTime(1, 0);
        var manual = day.atTime(2, 0);
        for (var start : List.of(automatic, manual)) {
            jdbc.update("INSERT INTO store_slot(merchant_id,store_id,start_at,end_at,capacity,price_cent,status)"
                    + " VALUES(?,?,?,?,10,1000,?)", merchantA, store, start, start.plusHours(1),
                    start.equals(automatic) ? "OPEN" : "CLOSED");
        }
        long price = 4_294_967_296L;
        for (String open : List.of("11:00:00", "08:00:00")) {
            var body = json.createObjectNode().put("openTime", open).put("closeTime", "22:00:00")
                    .put("is24h", false).put("endsNextDay", false).put("capacity", 10)
                    .put("slotPriceCent", price).put("overtimePriceCent", 100).put("overtimeCapCent", 3000)
                    .put("reason", "test");
            var preview = mvc.perform(post(path + "/rule-preview").header("Authorization", bearer(tokenA))
                    .contentType("application/json").content(body.toString()))
                    .andExpect(status().isOk()).andReturn().getResponse();
            body.put("previewHash", json.readTree(preview.getContentAsString()).at("/data/previewHash").asText());
            String version = mvc.perform(get(path).header("Authorization", bearer(tokenA)))
                    .andExpect(status().isOk()).andReturn().getResponse().getHeader("ETag");
            mvc.perform(put(path + "/rules").header("Authorization", bearer(tokenA))
                    .header("If-Match", version).header("Idempotency-Key", prefix + "-" + open.substring(0, 2))
                    .contentType("application/json").content(body.toString())).andExpect(status().isOk());
            assertEquals(open.startsWith("11") ? "CLOSED" : "OPEN",
                    jdbc.queryForObject("SELECT status FROM store_slot WHERE store_id=? AND start_at=?",
                            String.class, store, automatic));
            assertEquals("CLOSED", jdbc.queryForObject(
                    "SELECT status FROM store_slot WHERE store_id=? AND start_at=?", String.class, store, manual));
        }
        assertEquals(price, jdbc.queryForObject("SELECT price_cent FROM store_slot WHERE store_id=? AND start_at=?",
                Long.class, store, day.atTime(3, 0)));
    }

    @Test
    void loginUsesBcryptAndRejectsUnknownFieldsDuplicateFieldsAndWrongPasswords() throws Exception {
        mvc.perform(post("/admin/auth/login").contentType("application/json")
                .content(json.writeValueAsString(Map.of("username", prefix + "A", "password", "wrong"))))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        mvc.perform(post("/admin/auth/login").contentType("application/json")
                .content(json.writeValueAsString(Map.of("username", prefix + "A", "password", "长".repeat(25)))))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/admin/auth/login").contentType("application/json")
                .content("{\"username\":\"test\",\"password\":\"test\",\"merchantId\":\"999\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/admin/auth/login").contentType("application/json")
                .content("{\"username\":\"first\",\"username\":\"second\",\"password\":\"test\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/admin/me").header("Authorization", bearer(tokenA)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.merchantId").value(Long.toString(merchantA)))
                .andExpect(jsonPath("$.data.passwordHash").doesNotExist());
        mvc.perform(get("/admin/me").header("Authorization", bearer(tokenA + "tampered"))).andExpect(status().isUnauthorized());
    }

    @Test
    void accountMerchantAndVersionChangesRevokeExistingTokens() throws Exception {
        jdbc.update("UPDATE merchant SET status='DISABLED' WHERE id=?", merchantA);
        mvc.perform(get("/admin/me").header("Authorization", bearer(tokenA))).andExpect(status().isUnauthorized());
        jdbc.update("UPDATE merchant SET status='ACTIVE' WHERE id=?", merchantA);
        jdbc.update("UPDATE admin_user SET status='DISABLED' WHERE id=?", adminA);
        mvc.perform(get("/admin/me").header("Authorization", bearer(tokenA))).andExpect(status().isUnauthorized());
        jdbc.update("UPDATE admin_user SET status='ACTIVE',token_version=token_version+1 WHERE id=?", adminA);
        mvc.perform(get("/admin/me").header("Authorization", bearer(tokenA))).andExpect(status().isUnauthorized());
        mvc.perform(get("/admin/me").header("Authorization", bearer(tokenB))).andExpect(status().isOk());
    }

    @Test
    void logoutRevokesAllSessionsAndIsAuditedWithoutKeepingTokens() throws Exception {
        String second = login("A");
        mvc.perform(post("/admin/auth/logout").header("Authorization", bearer(tokenA)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.accepted").value(true));
        mvc.perform(get("/admin/me").header("Authorization", bearer(second))).andExpect(status().isUnauthorized());
        mvc.perform(post("/admin/auth/logout").header("Authorization", bearer(tokenA))).andExpect(status().isUnauthorized());
        assertEquals(1, count("SELECT COUNT(*) FROM business_event WHERE merchant_id=? AND event_type='ADMIN_LOGOUT'", merchantA));
        assertEquals(0, count("SELECT COUNT(*) FROM api_request WHERE principal_type='ADMIN' AND principal_id=?", adminA));
    }

    @Test
    void developmentCustomersCannotCallAdminRoutesAndAdminTokensCannotCallCustomerRoutes() throws Exception {
        String customer = customerLogin("CUSTOMER_A");
        mvc.perform(get("/app/me").header("Authorization", bearer(customer))).andExpect(status().isOk());
        mvc.perform(get("/admin/me").header("Authorization", bearer(customer))).andExpect(status().isForbidden());
        mvc.perform(get("/app/me").header("Authorization", bearer(tokenA))).andExpect(status().isForbidden());
        mvc.perform(post("/dev/auth/customer-login").header("X-Dev-Key", "wrong")
                .contentType("application/json").content("{\"fixtureKey\":\"CUSTOMER_A\"}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/dev/auth/customer-login").header("X-Dev-Key", FoundationTestProperties.DEV_KEY)
                .contentType("application/json").content("{\"fixtureKey\":\"ANY_USER\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/app/auth/wechat-login").contentType("application/json").content("{\"code\":\"test\"}"))
                .andExpect(status().isServiceUnavailable());
    }

    @Test
    void customerLogoutRevokesEveryExistingCustomerToken() throws Exception {
        String first = customerLogin("CUSTOMER_A");
        String second = customerLogin("CUSTOMER_A");
        mvc.perform(post("/app/auth/logout").header("Authorization", bearer(first))).andExpect(status().isOk());
        mvc.perform(get("/app/me").header("Authorization", bearer(first))).andExpect(status().isUnauthorized());
        mvc.perform(get("/app/me").header("Authorization", bearer(second))).andExpect(status().isUnauthorized());
        mvc.perform(get("/app/me").header("Authorization", bearer(customerLogin("CUSTOMER_A")))).andExpect(status().isOk());
    }

    @Test
    void customerProfileWritesReplayWithoutReusingThePhoneCode() throws Exception {
        String token = customerLogin("CUSTOMER_A");
        String otherToken = customerLogin("CUSTOMER_B");
        String path = "/app/me/phone-binding";
        String name = "Nickname " + prefix;
        var rename = patch("/app/me").header("Authorization", bearer(token)).header("Idempotency-Key", prefix + "-rename")
                .contentType("application/json").content(json.writeValueAsString(Map.of("nickname", name)));
        mvc.perform(rename).andExpect(status().isOk()).andExpect(jsonPath("$.data.nickname").value(name));
        mvc.perform(rename).andExpect(status().isOk()).andExpect(jsonPath("$.data.nickname").value(name));
        mvc.perform(patch("/app/me").header("Authorization", bearer(token)).header("Idempotency-Key", prefix + "-rename")
                .contentType("application/json").content("{\"nickname\":\"different\"}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("IDEMPOTENCY_CONFLICT"));
        String body = json.writeValueAsString(Map.of("phoneCode", "mock-" + prefix));
        var binding = post(path).header("Authorization", bearer(token)).header("Idempotency-Key", prefix + "-bind")
                .contentType("application/json").content(body);
        var result = mvc.perform(binding).andExpect(status().isOk()).andExpect(jsonPath("$.data.phoneVerified").value(true))
                .andExpect(jsonPath("$.data.phoneMasked").isString()).andExpect(jsonPath("$.data.phoneCiphertext").doesNotHaveJsonPath())
                .andReturn();
        var profile = json.readTree(result.getResponse().getContentAsString()).path("data");
        assertTrue(profile.path("phoneMasked").asText().matches("138\\*{4}\\d{4}"));
        long id = profile.path("id").asLong();
        assertTrue(jdbc.queryForObject("SELECT phone_ciphertext FROM customer_user WHERE id=?", String.class, id).startsWith("v1:"));
        mvc.perform(binding).andExpect(status().isOk()).andExpect(jsonPath("$.data.phoneMasked").value(profile.path("phoneMasked").asText()));
        mvc.perform(post(path).header("Authorization", bearer(otherToken)).header("Idempotency-Key", prefix + "-reuse")
                .contentType("application/json").content(body)).andExpect(status().isConflict());
        mvc.perform(delete(path).header("Authorization", bearer(token)).header("Idempotency-Key", prefix + "-unbind"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.phoneVerified").value(false));
        assertNull(jdbc.queryForObject("SELECT phone_ciphertext FROM customer_user WHERE id=?", String.class, id));
        assertNull(jdbc.queryForObject("SELECT phone_verified_at FROM customer_user WHERE id=?", String.class, id));
    }

    @Test
    void changingAnAdminPasswordRevokesOldTokensAndSavesOnlyBcrypt() throws Exception {
        String replacement = "new-foundation-test-password";
        String url = "/admin/me/password";
        mvc.perform(post(url).header("Authorization", bearer(tokenA)).contentType("application/json")
                .content(json.writeValueAsString(Map.of("oldPassword", PASSWORD, "newPassword", PASSWORD))))
                .andExpect(status().isBadRequest());
        mvc.perform(post(url).header("Authorization", bearer(tokenA)).contentType("application/json")
                .content(json.writeValueAsString(Map.of("oldPassword", PASSWORD, "newPassword", replacement))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.accepted").value(true));
        mvc.perform(get("/admin/me").header("Authorization", bearer(tokenA))).andExpect(status().isUnauthorized());
        String hash = jdbc.queryForObject("SELECT password_hash FROM admin_user WHERE id=?", String.class, adminA);
        assertTrue(passwords.matches(replacement, hash));
        assertFalse(passwords.matches(PASSWORD, hash));
    }

    @Test
    void adminLoginLimitCountsFailuresAndBlocksAtFive() throws Exception {
        var invalid = post("/admin/auth/login").with(r -> { r.setRemoteAddr(prefix); return r; }).contentType("application/json")
                .content(json.writeValueAsString(Map.of("username", prefix + "A", "password", "wrong-password")));
        for (int i = 0; i < 5; i++) mvc.perform(invalid).andExpect(status().isUnauthorized());
        mvc.perform(invalid).andExpect(status().isTooManyRequests());
    }

    @Test
    void databasePermissionsCannotEscalateOperatorsAndAuthoritiesAreReloaded() throws Exception {
        String token = login("operator");
        mvc.perform(get("/admin/me").header("Authorization", bearer(token)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.permissions.length()").value(1));
        mvc.perform(get("/admin/audit-events").header("Authorization", bearer(token))).andExpect(status().isOk());
        mvc.perform(patch("/admin/merchant").header("Authorization", bearer(token)).contentType("application/json")
                .content("{\"name\":\"forbidden\",\"reason\":\"test\"}"))
                .andExpect(status().isForbidden());
        jdbc.update("UPDATE admin_user SET permissions=jsonb_build_array() WHERE id=?", operator);
        mvc.perform(get("/admin/audit-events").header("Authorization", bearer(token))).andExpect(status().isForbidden());
    }

    @Test
    void renamingAtomicallyCommitsAnIdempotentResultAndOneAuditEvent() throws Exception {
        String etag = merchantEtag(tokenA);
        var first = mvc.perform(rename(tokenA, "rename-key-001", etag, "Updated", "manual change"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.name").value("Updated"))
                .andExpect(header().exists("ETag")).andReturn();
        mvc.perform(rename(tokenA, "rename-key-001", etag, "Updated", "manual change"))
                .andExpect(status().isOk()).andExpect(header().string("ETag", first.getResponse().getHeader("ETag")));
        mvc.perform(rename(tokenA, "rename-key-001", etag, "Changed request", "manual change"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("IDEMPOTENCY_CONFLICT"));
        assertEquals(1, count("SELECT COUNT(*) FROM api_request WHERE principal_type='ADMIN' AND principal_id=?", adminA));
        assertEquals(1, count("SELECT COUNT(*) FROM business_event WHERE merchant_id=? AND event_type='MERCHANT_NAME_CHANGED'", merchantA));
        assertEquals(prefix + "B", jdbc.queryForObject("SELECT name FROM merchant WHERE id=?", String.class, merchantB));
        String snapshot = jdbc.queryForObject("SELECT result_snapshot FROM api_request WHERE principal_type='ADMIN' AND principal_id=?", String.class, adminA);
        assertFalse(snapshot.contains(tokenA));
        assertFalse(snapshot.contains("password"));
        String auditRequest = jdbc.queryForObject("SELECT request_id FROM business_event WHERE merchant_id=? AND event_type='MERCHANT_NAME_CHANGED'", String.class, merchantA);
        assertEquals(first.getResponse().getHeader("X-Request-Id"), auditRequest);
    }

    @Test
    void missingHeadersStaleEtagsAndForbiddenOwnerFieldsLeaveNoWrite() throws Exception {
        String etag = merchantEtag(tokenA);
        mvc.perform(rename(tokenA, null, etag, "bad", "test")).andExpect(status().isBadRequest());
        mvc.perform(rename(tokenA, "short", etag, "bad", "test")).andExpect(status().isBadRequest());
        mvc.perform(rename(tokenA, "missing-etag", null, "bad", "test")).andExpect(status().isPreconditionRequired());
        mvc.perform(rename(tokenA, "stale-etag-001", "\"stale\"", "bad", "test"))
                .andExpect(status().isPreconditionFailed());
        mvc.perform(patch("/admin/merchant").header("Authorization", bearer(tokenA)).header("Idempotency-Key", "injected-owner")
                .header("If-Match", etag).contentType("application/json")
                .content("{\"name\":\"bad\",\"reason\":\"test\",\"merchantId\":\"" + merchantB + "\"}"))
                .andExpect(status().isBadRequest());
        assertEquals(0, count("SELECT COUNT(*) FROM api_request WHERE principal_type='ADMIN' AND principal_id=?", adminA));
        assertEquals(prefix + "A", jdbc.queryForObject("SELECT name FROM merchant WHERE id=?", String.class, merchantA));
    }

    @Test
    void headerAndQueryMerchantIdsCannotChangeTheAuthenticatedMerchant() throws Exception {
        mvc.perform(get("/admin/merchant").header("Authorization", bearer(tokenA)).header("X-Merchant-Id", merchantB)
                .param("merchantId", Long.toString(merchantB)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.id").value(Long.toString(merchantA)));
        mvc.perform(rename(tokenA, "owner-spoof-key", merchantEtag(tokenA), "Still A", "test")
                .header("X-Merchant-Id", merchantB).param("merchantId", Long.toString(merchantB)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.id").value(Long.toString(merchantA)));
        assertEquals(prefix + "B", jdbc.queryForObject("SELECT name FROM merchant WHERE id=?", String.class, merchantB));
    }

    @Test
    void actualHttpLoginRenameReplayAuditAndLogoutWorkUnderTheConfiguredContextPath() throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            String base = "http://127.0.0.1:" + port + "/api/v1";
            assertEquals(401, client.send(HttpRequest.newBuilder(URI.create(base + "/admin/me")).GET().build(),
                    HttpResponse.BodyHandlers.discarding()).statusCode());
            var login = client.send(HttpRequest.newBuilder(URI.create(base + "/admin/auth/login"))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(Map.of("username", prefix + "A", "password", PASSWORD))))
                    .build(), HttpResponse.BodyHandlers.ofString());
            assertEquals(200, login.statusCode());
            assertEquals("no-store", login.headers().firstValue("Cache-Control").orElseThrow());
            var loginData = json.readTree(login.body()).path("data");
            assertEquals(7200, loginData.path("expiresIn").asInt());
            assertFalse(loginData.has("refreshToken"));
            String token = loginData.path("accessToken").asText();
            var merchant = client.send(HttpRequest.newBuilder(URI.create(base + "/admin/merchant"))
                    .header("Authorization", bearer(token)).GET().build(), HttpResponse.BodyHandlers.ofString());
            assertEquals(200, merchant.statusCode());
            assertEquals(Long.toString(merchantA), json.readTree(merchant.body()).path("data").path("id").asText());
            var patch = HttpRequest.newBuilder(URI.create(base + "/admin/merchant"))
                    .header("Authorization", bearer(token)).header("Content-Type", "application/json")
                    .header("Idempotency-Key", "http-rename-key").header("If-Match", merchant.headers().firstValue("ETag").orElseThrow())
                    .method("PATCH", HttpRequest.BodyPublishers.ofString("{\"name\":\"HTTP verified\",\"reason\":\"test\"}")).build();
            var first = client.send(patch, HttpResponse.BodyHandlers.ofString());
            var replay = client.send(patch, HttpResponse.BodyHandlers.ofString());
            assertEquals(200, first.statusCode());
            assertEquals(200, replay.statusCode());
            assertEquals(json.readTree(first.body()).path("data"), json.readTree(replay.body()).path("data"));
            assertNotEquals(first.headers().firstValue("X-Request-Id"), replay.headers().firstValue("X-Request-Id"));
            var events = client.send(HttpRequest.newBuilder(URI.create(base + "/admin/audit-events"))
                    .header("Authorization", bearer(token)).GET().build(), HttpResponse.BodyHandlers.ofString());
            assertEquals(200, events.statusCode());
            assertTrue(json.readTree(events.body()).path("data").path("items").findValuesAsText("eventType").contains("MERCHANT_NAME_CHANGED"));
            assertEquals(1, count("SELECT COUNT(*) FROM business_event WHERE merchant_id=? AND event_type='MERCHANT_NAME_CHANGED'", merchantA));
            assertEquals(200, client.send(HttpRequest.newBuilder(URI.create(base + "/admin/auth/logout"))
                    .header("Authorization", bearer(token)).POST(HttpRequest.BodyPublishers.noBody()).build(),
                    HttpResponse.BodyHandlers.discarding()).statusCode());
            assertEquals(401, client.send(HttpRequest.newBuilder(URI.create(base + "/admin/me"))
                    .header("Authorization", bearer(token)).GET().build(), HttpResponse.BodyHandlers.discarding()).statusCode());
        }
    }

    @Test
    void auditReadsAreTenantScopedAndValidateIdsAndTimeRanges() throws Exception {
        long foreign = jdbc.queryForObject("SELECT MIN(id) FROM business_event WHERE merchant_id=?", Long.class, merchantB);
        mvc.perform(get("/admin/audit-events/" + foreign).header("Authorization", bearer(tokenA)))
                .andExpect(status().isNotFound());
        var response = mvc.perform(get("/admin/audit-events").header("Authorization", bearer(tokenA)))
                .andExpect(status().isOk()).andReturn();
        for (var item : json.readTree(response.getResponse().getContentAsString()).path("data").path("items")) {
            assertEquals(Long.toString(adminA), item.path("adminId").asText());
        }
        mvc.perform(get("/admin/audit-events/9223372036854775808").header("Authorization", bearer(tokenA)))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/admin/audit-events").param("targetType", "STORE").header("Authorization", bearer(tokenA)))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/admin/audit-events").param("from", "2026-01-01T00:00:00Z").param("to", "2026-03-01T00:00:00Z")
                .header("Authorization", bearer(tokenA))).andExpect(status().isBadRequest());
    }

    @Test
    void mybatisFiltersReadsUpdatesJoinsAndExplicitInsertOwners() throws Exception {
        long own = insertStore(merchantA);
        long other = insertStore(merchantB);
        var identity = identities.load(Identity.Type.ADMIN, adminA);
        as(identity, () -> {
            assertEquals(1, probe.selectList(null).size());
            assertNull(probe.selectById(other));
            assertEquals(0, probe.rename(other, "wrong-tenant"));
            assertEquals(1, probe.rename(own, "own-store"));
            assertEquals(1, probe.joinStores().size());
            assertThrows(Exception.class, () -> probe.insertNamed(merchantB, "wrong"));
            assertEquals(1, probe.insertNamed(merchantA, "allowed"));
            assertEquals(1, probe.insertWithImplicitMerchant());
            assertThrows(Exception.class, () -> probe.insertTwoMerchants(merchantA, merchantB));
            assertThrows(Exception.class, probe::globalCustomers);
            assertThrows(Exception.class, () -> probe.move(own, merchantB));
            assertNull(merchants.selectById(merchantB));
            return null;
        });
        assertNull(SecurityContextHolder.getContext().getAuthentication());
        assertThrows(Exception.class, () -> probe.selectList(null));
        assertEquals(1, count("SELECT COUNT(*) FROM store WHERE merchant_id=?", merchantB));
    }

    @Test
    void concurrentDuplicateRequestsProduceOneBusinessWriteAndOneAudit() throws Exception {
        var identity = identities.load(Identity.Type.ADMIN, adminA);
        var start = new CountDownLatch(1);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var futures = new ArrayList<java.util.concurrent.Future<IdempotencyService.Outcome<Map>>>();
            for (int i = 0; i < 6; i++) futures.add(executor.submit(() -> {
                start.await();
                return as(identity, () -> idempotency.execute("concurrentRename", "PATCH", "/api/v1/admin/merchant",
                        "concurrent-key", Map.of("name", "Once"), Map.class, () -> {
                            merchants.rename(merchantA, "Once");
                            audit.append(merchantA, "CONCURRENT_TEST", "MERCHANT", merchantA, "test", Map.of("summary", "once"));
                            return new IdempotencyService.Outcome<>(200, Map.of("name", "Once"));
                        }));
            }));
            start.countDown();
            for (var future : futures) assertEquals("Once", future.get(15, java.util.concurrent.TimeUnit.SECONDS).data().get("name"));
        }
        assertEquals(1, count("SELECT COUNT(*) FROM api_request WHERE principal_type='ADMIN' AND principal_id=?", adminA));
        assertEquals(1, count("SELECT COUNT(*) FROM business_event WHERE merchant_id=? AND event_type='CONCURRENT_TEST'", merchantA));
    }

    @Test
    void concurrentAdministratorsWithOneEtagCannotOverwriteEachOther() throws Exception {
        insertAdmin(merchantA, "otherAdmin", "ADMIN", "[]");
        String otherToken = login("otherAdmin");
        String etag = merchantEtag(tokenA);
        var start = new CountDownLatch(1);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = executor.submit(() -> {
                start.await();
                return mvc.perform(rename(tokenA, "etag-first-key", etag, "First", "test")).andReturn().getResponse().getStatus();
            });
            var second = executor.submit(() -> {
                start.await();
                return mvc.perform(rename(otherToken, "etag-second-key", etag, "Second", "test")).andReturn().getResponse().getStatus();
            });
            start.countDown();
            assertEquals(List.of(200, 412), java.util.stream.Stream.of(first.get(15, java.util.concurrent.TimeUnit.SECONDS),
                    second.get(15, java.util.concurrent.TimeUnit.SECONDS)).sorted().toList());
        }
        assertEquals(1, count("SELECT COUNT(*) FROM business_event WHERE merchant_id=? AND event_type='MERCHANT_NAME_CHANGED'", merchantA));
        assertEquals(1, count("SELECT COUNT(*) FROM api_request WHERE principal_id IN (SELECT id FROM admin_user WHERE merchant_id=?) AND principal_type='ADMIN'", merchantA));
    }

    @Test
    void businessFailureRollsBackDomainAuditAndClaimAndTheSameKeyCanRetry() throws Exception {
        var identity = identities.load(Identity.Type.ADMIN, adminA);
        as(identity, () -> {
            assertThrows(IllegalStateException.class, () -> idempotency.execute("rollbackTest", "PATCH", "/api/v1/admin/merchant",
                    "rollback-key", Map.of("name", "Rollback"), Map.class, () -> {
                        merchants.rename(merchantA, "Must rollback");
                        audit.append(merchantA, "ROLLBACK_TEST", "MERCHANT", merchantA, "test", Map.of("summary", "must rollback"));
                        throw new IllegalStateException("forced failure");
                    }));
            assertEquals(0, count("SELECT COUNT(*) FROM api_request WHERE principal_type='ADMIN' AND principal_id=?", adminA));
            assertEquals(0, count("SELECT COUNT(*) FROM business_event WHERE merchant_id=? AND event_type='ROLLBACK_TEST'", merchantA));
            assertEquals(prefix + "A", jdbc.queryForObject("SELECT name FROM merchant WHERE id=?", String.class, merchantA));
            idempotency.execute("rollbackTest", "PATCH", "/api/v1/admin/merchant", "rollback-key", Map.of("name", "Rollback"), Map.class,
                    () -> new IdempotencyService.Outcome<>(200, Map.of("accepted", true)));
            return null;
        });
        assertEquals(1, count("SELECT COUNT(*) FROM api_request WHERE principal_type='ADMIN' AND principal_id=?", adminA));
    }

    @Test
    void changedBodiesPathsAndPrincipalsHaveTheSpecifiedIdempotencyScopes() throws Exception {
        var identityA = identities.load(Identity.Type.ADMIN, adminA);
        var identityB = identities.load(Identity.Type.ADMIN, adminB);
        as(identityA, () -> {
            var firstBody = new java.util.LinkedHashMap<String, Object>();
            firstBody.put("a", 1); firstBody.put("b", 2);
            idempotency.execute("scopeTest", "POST", "/api/v1/admin/test/1", "shared-key", firstBody, Map.class,
                    () -> new IdempotencyService.Outcome<>(201, Map.of("id", "1")));
            var replay = idempotency.execute("scopeTest", "POST", "/api/v1/admin/test/1", "shared-key", Map.of("b", 2, "a", 1), Map.class,
                    () -> { throw new AssertionError("Canonical JSON replay must not rerun the callback"); });
            assertEquals(201, replay.status());
            var conflict = assertThrows(BusinessException.class, () -> idempotency.execute("scopeTest", "POST", "/api/v1/admin/test/1",
                    "shared-key", Map.of("a", 3), Map.class, () -> null));
            assertEquals(ErrorCode.IDEMPOTENCY_CONFLICT, conflict.code());
            idempotency.execute("scopeTest", "POST", "/api/v1/admin/test/2", "shared-key", Map.of(), Map.class,
                    () -> new IdempotencyService.Outcome<>(200, Map.of("id", "2")));
            return null;
        });
        as(identityB, () -> idempotency.execute("scopeTest", "POST", "/api/v1/admin/test/1", "shared-key", Map.of(), Map.class,
                () -> new IdempotencyService.Outcome<>(200, Map.of("id", "B"))));
        assertEquals(2, count("SELECT COUNT(*) FROM api_request WHERE principal_type='ADMIN' AND principal_id=?", adminA));
        assertEquals(1, count("SELECT COUNT(*) FROM api_request WHERE principal_type='ADMIN' AND principal_id=?", adminB));
    }

    @Test
    void revokedIdentitiesCannotReplayAndSecretResultsRollbackInsteadOfPersisting() throws Exception {
        var identity = identities.load(Identity.Type.ADMIN, adminA);
        as(identity, () -> {
            assertThrows(IllegalArgumentException.class, () -> idempotency.execute("secretResult", "POST", "/api/v1/admin/test",
                    "secret-key", Map.of(), Map.class, () -> {
                        merchants.rename(merchantA, "must rollback");
                        return new IdempotencyService.Outcome<>(200, Map.of("accessToken", "never-store-this"));
                    }));
            assertEquals(0, count("SELECT COUNT(*) FROM api_request WHERE principal_type='ADMIN' AND principal_id=?", adminA));
            idempotency.execute("revokedReplay", "POST", "/api/v1/admin/test", "revoked-key", Map.of(), Map.class,
                    () -> new IdempotencyService.Outcome<>(200, Map.of("accepted", true)));
            jdbc.update("UPDATE admin_user SET token_version=token_version+1 WHERE id=?", adminA);
            assertEquals(ErrorCode.UNAUTHENTICATED, assertThrows(BusinessException.class,
                    () -> idempotency.execute("revokedReplay", "POST", "/api/v1/admin/test", "revoked-key", Map.of(), Map.class, () -> null)).code());
            return null;
        });
    }

    @Test
    void auditAppendRequiresABusinessTransactionAndDatabaseRoleForbidsMutation() throws Exception {
        as(identities.load(Identity.Type.ADMIN, adminA), () -> {
            assertThrows(org.springframework.transaction.IllegalTransactionStateException.class,
                    () -> audit.append(merchantA, "NO_TRANSACTION", "MERCHANT", merchantA, "test", Map.of()));
            new TransactionTemplate(manager).executeWithoutResult(tx -> audit.append(merchantA, "REDACTED_TEST", "MERCHANT", merchantA,
                    "test", Map.of("summary", "safe", "password", "raw-secret")));
            return null;
        });
        String detail = jdbc.queryForObject("SELECT detail FROM business_event WHERE merchant_id=? AND event_type='REDACTED_TEST'", String.class, merchantA);
        assertFalse(detail.contains("raw-secret"));
        assertTrue(detail.contains("[REDACTED]"));
        assertThrows(DataAccessException.class, () -> jdbc.update("UPDATE business_event SET reason='changed' WHERE merchant_id=?", merchantA));
        assertThrows(DataAccessException.class, () -> jdbc.update("DELETE FROM business_event WHERE merchant_id=?", merchantA));
    }

    @Test
    void customerAuditActorComesFromIdentityAndCannotCrossMerchantMemberships() throws Exception {
        customerLogin("CUSTOMER_B");
        long user = jdbc.queryForObject("SELECT id FROM customer_user WHERE wx_app_id='dev:fixture' AND openid='CUSTOMER_B'", Long.class);
        jdbc.update("INSERT INTO merchant_customer(merchant_id,user_id) VALUES(?,?)", merchantA, user);
        as(identities.load(Identity.Type.CUSTOMER, user), () -> {
            new TransactionTemplate(manager).executeWithoutResult(tx -> audit.append(merchantA, "CUSTOMER_AUDIT_TEST", "MERCHANT", merchantA,
                    null, Map.of("summary", "customer action")));
            var failure = assertThrows(BusinessException.class, () -> new TransactionTemplate(manager).executeWithoutResult(tx ->
                    audit.append(merchantB, "CUSTOMER_AUDIT_TEST", "MERCHANT", merchantB, null, Map.of())));
            assertEquals(ErrorCode.NOT_FOUND, failure.code());
            return null;
        });
        var event = jdbc.queryForMap("SELECT actor_type,user_id,admin_id FROM business_event WHERE merchant_id=? AND event_type='CUSTOMER_AUDIT_TEST'", merchantA);
        assertEquals("CUSTOMER", event.get("actor_type"));
        assertEquals(user, ((Number) event.get("user_id")).longValue());
        assertNull(event.get("admin_id"));
        assertEquals(0, count("SELECT COUNT(*) FROM business_event WHERE merchant_id=? AND event_type='CUSTOMER_AUDIT_TEST'", merchantB));
    }

    @Test
    void postgresRateLimitsAreAtomicAndDoNotPersistRawIdentifiers() {
        String identifier = prefix + "-rate-test";
        for (int i = 0; i < 3; i++) limiter.check("test", identifier, 3, 60);
        assertEquals(ErrorCode.RATE_LIMITED, assertThrows(BusinessException.class, () -> limiter.check("test", identifier, 3, 60)).code());
    }

    @Test
    void appealsRequireOwnedSuccessfulPaymentAndItsOriginalStore() throws Exception {
        long store=insertStore(merchantA), other=insertStore(merchantA);
        jdbc.update("UPDATE store SET status='OPEN' WHERE merchant_id=?",merchantA);
        var user=bookingCustomer();
        long order=paidOrder(user,store,java.time.LocalDateTime.now(java.time.ZoneOffset.UTC).withNano(0).plusDays(2),true);
        long payment=jdbc.queryForObject("SELECT id FROM payment_record WHERE order_id=?",Long.class,order);
        var raw=mvc.perform(get("/admin/orders/"+order).header("Authorization",bearer(tokenA)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertEquals("WALLET",json.readTree(raw).at("/data/paymentChannel").asText());
        assertEquals(1000,json.readTree(raw).at("/data/refundableCent").asLong());
        jdbc.update("UPDATE store SET status='CLOSED' WHERE id=?",store);
        raw=mvc.perform(get("/app/support/stores?orderId="+order).header("Authorization",bearer(user)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertEquals(store,json.readTree(raw).at("/data/0/id").asLong());
        raw=mvc.perform(get("/app/support/payments?paymentId="+payment).header("Authorization",bearer(user)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertEquals(store,json.readTree(raw).at("/data/0/storeId").asLong());
        for (long id : List.of(other,store)) {
            mvc.perform(post("/app/support").header("Authorization",bearer(user))
                    .header("Idempotency-Key",prefix+"-appeal-"+id).contentType("application/json")
                    .content(json.writeValueAsString(Map.of("category","APPEAL","storeId",id,"paymentId",payment,"description","核对余额"))))
                    .andExpect(id==store?status().isCreated():status().isNotFound());
        }
        mvc.perform(post("/app/support").header("Authorization",bearer(user))
                .header("Idempotency-Key",prefix+"-no-payment").contentType("application/json")
                .content(json.writeValueAsString(Map.of("category","APPEAL","storeId",store,"orderId",order,"description","核对余额"))))
                .andExpect(status().isBadRequest());
    }

    @Test
    void serviceRequestsRespectStoreTenantAndCustomerBoundaries() throws Exception {
        long store=insertStore(merchantA), other=insertStore(merchantA);
        jdbc.update("UPDATE store SET status='OPEN' WHERE merchant_id=?",merchantA);
        var user=customerLogin("CUSTOMER_A");
        var request=post("/app/support").header("Authorization",bearer(user))
                .header("Idempotency-Key",prefix+"-service").contentType("application/json")
                .content(json.writeValueAsString(Map.of("category","FAULT","storeId",store,"description","门禁无法响应")));
        String raw=mvc.perform(request).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        long id=json.readTree(raw).at("/data/id").asLong();
        mvc.perform(get("/app/support/"+id).header("Authorization",bearer(customerLogin("CUSTOMER_B"))))
                .andExpect(status().isNotFound());
        mvc.perform(get("/admin/support/"+id).header("Authorization",bearer(tokenB))).andExpect(status().isNotFound());
        var old=login("operator");
        var role=mvc.perform(post("/admin/team/roles").header("Authorization",bearer(tokenA))
                .header("Idempotency-Key",prefix+"-role").contentType("application/json")
                .content(json.writeValueAsString(Map.of("name","值班","permissions",List.of("STORE_READ","STORE_CONTROL","REVIEW_READ","REVIEW_HANDLE")))))
                .andExpect(status().isOk()).andReturn();
        var roleId=json.readTree(role.getResponse().getContentAsString()).at("/data/id").asLong();
        mvc.perform(put("/admin/team/staff/"+operator).header("Authorization",bearer(tokenA))
                .header("Idempotency-Key",prefix+"-scope").contentType("application/json")
                .content(json.writeValueAsString(Map.of("roleId",roleId,"storeIds",List.of(other),"version",0))))
                .andExpect(status().isOk());
        mvc.perform(get("/admin/me").header("Authorization",bearer(old))).andExpect(status().isUnauthorized());
        var scoped=login("operator");
        mvc.perform(get("/admin/stores").header("Authorization",bearer(scoped))).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1)).andExpect(jsonPath("$.data.items[0].id").value(Long.toString(other)));
        mvc.perform(get("/admin/support/"+id).header("Authorization",bearer(scoped))).andExpect(status().isNotFound());
        mvc.perform(put("/admin/support/stores/"+store).header("Authorization",bearer(scoped))
                .header("Idempotency-Key",prefix+"-write").contentType("application/json").content("{\"phone\":\"0571-12345678\"}"))
                .andExpect(status().isNotFound());
        mvc.perform(get("/admin/merchant/credit").header("Authorization",bearer(scoped))).andExpect(status().isForbidden());
        mvc.perform(get("/admin/support/"+id).header("Authorization",bearer(tokenA))).andExpect(status().isOk());
    }

    @Test
    void adjacentSlotsAreOneIdempotentTransactionWithIndependentOrders() throws Exception {
        long store=insertStore(merchantA);
        jdbc.update("UPDATE store SET status='OPEN' WHERE id=?",store);
        String token=bookingCustomer();
        var start=java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).plusDays(5).atTime(3,17);
        for(int i=0;i<3;i++) {
            jdbc.update("INSERT INTO store_slot(merchant_id,store_id,start_at,end_at,capacity,price_cent) VALUES(?,?,?,?,10,1000)",
                    merchantA,store,start.plusHours(i),start.plusHours(i+1));
        }
        var slots=jdbc.queryForList("SELECT id FROM store_slot WHERE store_id=? ORDER BY start_at",String.class,store);
        for (int step:new int[]{0,1,2,2}) {
            var request=post("/app/orders/batch").header("Authorization",bearer(token))
                    .header("Idempotency-Key",prefix+"-batch"+step).contentType("application/json")
                    .content(json.writeValueAsString(Map.of("slotIds",List.of(slots.get(0),slots.get(step==0?2:1)),
                            "benefitType","TIME_FEE","channel","MOCK","expectedAmountCent",step==1?1900:2000)));
            mvc.perform(request).andExpect(status().is(step==0?422:step==1?409:201));
            assertEquals(step<2?0:2,count("SELECT SUM(reserved_count) FROM store_slot WHERE store_id=?",store));
            assertEquals(step<2?0:2,count("SELECT COUNT(*) FROM payment_record WHERE merchant_id=? AND kind='RECEIPT'",merchantA));
        }
        long id=count("SELECT MIN(id) FROM booking_order WHERE store_id=?",store);
        mvc.perform(post("/admin/orders/"+id+"/manual-cancellation").header("Authorization",bearer(tokenA))
                .header("Idempotency-Key",prefix+"-cancel").contentType("application/json").content("{\"reason\":\"场馆检修\"}"))
                .andExpect(status().isAccepted());
        mvc.perform(get("/admin/merchant/credit").header("Authorization",bearer(tokenA)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.score").value(98));
        mvc.perform(get("/admin/merchant/credit-events").header("Authorization",bearer(tokenB)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.total").value(0));
        assertEquals(1,count("SELECT SUM(reserved_count) FROM store_slot WHERE store_id=?",store));
    }

    private long insertMerchant(String name) {
        jdbc.update("INSERT INTO merchant(name) VALUES(?)", name);
        return jdbc.queryForObject("SELECT id FROM merchant WHERE name=?", Long.class, name);
    }

    private long insertAdmin(long merchant, String suffix, String role, String permissions) {
        jdbc.update("INSERT INTO admin_user(merchant_id,username,password_hash,role,permissions) VALUES(?,?,?,?,?)",
                merchant, prefix + suffix, passwordHash, role, permissions);
        return jdbc.queryForObject("SELECT id FROM admin_user WHERE username=?", Long.class, prefix + suffix);
    }

    @Test
    void studioAloneDoesNotEnableQuickTests() throws Exception {
        String path="/admin/studio/"+insertStore(merchantA)+"/quick-tests";
        visitHttp("GET",path,tokenA,null,404,false);
        visitHttp("POST",path,tokenA,Map.of("gateId","1","userId","1","scenario","ENTRY"),404,false);
        visitHttp("POST",path+"/1/clear",tokenA,Map.of(),404,false);
    }

    @Test
    void studioClipsRequireScopedAdministratorAndRejectUnboundedUploads() throws Exception {
        long store = insertStore(merchantA);
        jdbc.update("""
            INSERT INTO device(merchant_id,store_id,name,device_type,direction,provider,provider_account_ref,
                provider_device_id,capabilities,online_status)
            VALUES(?,?,'Camera','CAMERA','INDOOR','MOCK',?,'video','{}','ONLINE')
            """,merchantA,store,prefix);
        String base="/admin/studio/"+store+"/video/";
        String op=login("operator");
        visitHttp("GET",base+"clips",op,null,403,false);
        visitHttp("GET",base+"clips",tokenB,null,404,false);
        visitHttp("GET",base+"clips",tokenA,null,200,false);
        mvc.perform(post(base+"clips").contentType("video/webm").content(new byte[32])
                .header("Authorization",bearer(tokenA))).andExpect(status().isUnsupportedMediaType());
        mvc.perform(post(base+"clips").contentType("video/webm").content(new byte[2097153])
                .header("Authorization",bearer(tokenA))).andExpect(status().isPayloadTooLarge());
        jdbc.update("UPDATE admin_user SET store_scope='[]' WHERE id=?",adminA);
        visitHttp("GET",base+"clips",tokenA,null,404,false);
        visitHttp("GET","/admin/studio/"+store+"/gates",tokenA,null,404,false);
    }

    @Test
    void cameraStudioLinksPaidPassToOneGateAndSettles() throws Exception {
        long store = insertStore(merchantA);
        jdbc.update("UPDATE store SET status='OPEN',light_mode='AUTO' WHERE id=?", store);
        jdbc.update("INSERT INTO customer_user(wx_app_id,openid) VALUES('studio-test',?)",prefix);
        long user = jdbc.queryForObject("SELECT id FROM customer_user WHERE openid=? AND wx_app_id='studio-test'",Long.class,prefix);
        String customer = testTokens.issue(identities.load(Identity.Type.CUSTOMER,user));
        for (var kind : List.of("ACCESS","CAMERA","LIGHT")) {
            jdbc.update("""
                INSERT INTO device(merchant_id,store_id,name,device_type,direction,provider,provider_account_ref,
                  provider_device_id,scan_code,capabilities,online_status)
                VALUES(?,?,?,?,?,'MOCK',?,?,?,jsonb_build_object('remoteOpen',true),'ONLINE')
                """,merchantA,store,kind,kind,kind.equals("ACCESS")?"ENTRY":"ENVIRONMENT",prefix,kind,prefix+kind);
        }
        String admin="/admin/studio/"+store+"/";
        String gate=visitHttp("GET",admin+"gates",tokenA,null,200,false).at("/0/id").asText();
        assertTrue(visitHttp("GET",admin+"gates",tokenB,null,200,false).isEmpty());
        var seen=Map.of("gateId",gate,"person",true);
        var quiet=Map.of("gateId",gate,"person",false);
        visitHttp("POST",admin+"observe",tokenB,seen,404,false);
        visitHttp("POST",admin+"observe",tokenA,seen,200,false);
        assertEquals(1,visitHttp("POST",admin+"observe",tokenA,quiet,200,false).at("/status/alarms").asInt());
        long order=paidOrder(customer,store,java.time.LocalDateTime.now(java.time.ZoneOffset.UTC).withNano(0).plusHours(1));
        String path="/app/orders/"+order+"/";
        assertFalse(visitHttp("GET","/app/access-points/"+prefix+"ACCESS",customer,null,200,false).hasNonNull("orderId"));
        // Advance the fixture to its reserved interval, without inserting a credential.
        jdbc.update("UPDATE booking_order SET start_at=LOCALTIMESTAMP(3)-INTERVAL '1 MINUTE',pay_deadline=LOCALTIMESTAMP(3)-INTERVAL '1 MINUTE' WHERE id=?",order);
        jdbc.update("UPDATE credential_window SET valid_from=LOCALTIMESTAMP(3)-INTERVAL '1 MINUTE' WHERE store_id=?",store);
        var point=visitHttp("GET","/app/access-points/"+prefix+"ACCESS",customer,null,200,false);
        assertEquals(order,point.path("orderId").asLong());
        assertEquals("fixture",point.path("storeName").asText());
        var open=visitHttp("POST",path+"open-requests",customer,Map.of("scanCode",prefix+"ACCESS","startVisitOnSuccess",true),202,false);
        deviceEvents.recoverEvents();
        var status=visitHttp("POST",admin+"observe",tokenA,quiet,200,false).path("status");
        assertTrue(status.path("opened").asBoolean());
        assertTrue(status.path("lit").asBoolean());
        assertEquals(1,status.path("occupants").asInt());
        var finish=visitHttp("POST","/app/visits/"+open.path("visitId").asText()+"/finish",customer,Map.of(),200,false);
        assertEquals("SETTLED",finish.at("/settlement/status").asText());
        assertEquals(20,visitHttp("POST",admin+"observe",tokenA,quiet,200,false).path("remaining").asInt());
        assertTrue(visitHttp("POST",admin+"observe",tokenA,seen,200,false).path("remaining").isNull());
        deviceEvents.recoverEvents();
        assertEquals(1,count("SELECT COUNT(*) FROM access_credential WHERE store_id=? AND observed_status='REVOKED' AND observed_generation=generation",store));
        assertFalse(visitHttp("GET","/app/access-points/"+prefix+"ACCESS",customer,null,200,false).hasNonNull("orderId"));
    }

    private long insertStore(long merchant) {
        jdbc.update("INSERT INTO store(merchant_id,name,address,images,open_time,close_time,capacity) VALUES(?,'fixture','test',jsonb_build_array(),'08:00:00','22:00:00',10)", merchant);
        return jdbc.queryForObject("SELECT MAX(id) FROM store WHERE merchant_id=?", Long.class, merchant);
    }

    private String login(String suffix) throws Exception {
        var result = mvc.perform(post("/admin/auth/login").with(r -> { r.setRemoteAddr(prefix); return r; })
                .contentType("application/json").content(json.writeValueAsString(Map.of("username", prefix + suffix, "password", PASSWORD))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.expiresIn").value(7200))
                .andExpect(jsonPath("$.data.refreshToken").doesNotExist()).andReturn();
        return json.readTree(result.getResponse().getContentAsString()).path("data").path("accessToken").asText();
    }

    // Reservation windows span merchants and survive repeated runs on the same foundation database.
    private String bookingCustomer() {
        long user = jdbc.queryForObject("INSERT INTO customer_user(wx_app_id,openid) VALUES('visit-fixture',?) RETURNING id",
                Long.class, prefix);
        return testTokens.issue(identities.load(Identity.Type.CUSTOMER, user));
    }

    private String customerLogin(String fixture) throws Exception {
        var result = mvc.perform(post("/dev/auth/customer-login").header("X-Dev-Key", FoundationTestProperties.DEV_KEY)
                .contentType("application/json").content(json.writeValueAsString(Map.of("fixtureKey", fixture))))
                .andExpect(status().isOk()).andReturn();
        return json.readTree(result.getResponse().getContentAsString()).path("data").path("accessToken").asText();
    }

    private String merchantEtag(String token) throws Exception {
        return mvc.perform(get("/admin/merchant").header("Authorization", bearer(token)))
                .andExpect(status().isOk()).andReturn().getResponse().getHeader("ETag");
    }

    private MockHttpServletRequestBuilder rename(String token, String key, String etag, String name, String reason) throws Exception {
        var request = patch("/admin/merchant").header("Authorization", bearer(token)).contentType("application/json")
                .content(json.writeValueAsString(Map.of("name", name, "reason", reason)));
        if (key != null) request.header("Idempotency-Key", key);
        if (etag != null) request.header("If-Match", etag);
        return request;
    }

    private long count(String sql, Object... args) { return jdbc.queryForObject(sql, Long.class, args); }
    private static String bearer(String token) { return "Bearer " + token; }

    private <T> T as(Identity identity, Callable<T> work) throws Exception {
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(identity, null, identity.authorities()));
        SecurityContextHolder.setContext(context);
        try { return work.call(); }
        finally { SecurityContextHolder.clearContext(); }
    }

    interface ProbeMapper extends BaseMapper<Store> {
        @Update("UPDATE store SET name=#{name} WHERE id=#{id}") int rename(@Param("id") long id, @Param("name") String name);
        @Update("UPDATE store SET merchant_id=#{merchant} WHERE id=#{id}") int move(@Param("id") long id, @Param("merchant") long merchant);
        @Select("SELECT s.id FROM store s JOIN merchant m ON m.id=s.merchant_id") List<Long> joinStores();
        @Insert("INSERT INTO store(merchant_id,name,address,images,open_time,close_time,capacity) "
                + "VALUES(#{merchantId},#{name},'test',jsonb_build_array(),'08:00:00','22:00:00',10)")
        int insertNamed(@Param("merchantId") long merchantId, @Param("name") String name);
        @Insert("INSERT INTO store(name,address,images,open_time,close_time,capacity) VALUES('implicit','test',jsonb_build_array(),'08:00:00','22:00:00',10)")
        int insertWithImplicitMerchant();
        @Insert("INSERT INTO store(merchant_id,name,address,images,open_time,close_time,capacity) "
                + "VALUES(#{first},'first','test',jsonb_build_array(),'08:00:00','22:00:00',10),(#{second},'second','test',jsonb_build_array(),'08:00:00','22:00:00',10)")
        int insertTwoMerchants(@Param("first") long first, @Param("second") long second);
        @Select("SELECT id FROM customer_user") List<Long> globalCustomers();
    }
}
