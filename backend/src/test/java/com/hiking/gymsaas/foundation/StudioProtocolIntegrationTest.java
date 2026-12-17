package com.hiking.gymsaas.foundation;

import static org.junit.jupiter.api.Assertions.*;
import com.fasterxml.jackson.databind.*;
import com.hiking.gymsaas.common.security.*;
import com.hiking.gymsaas.account.service.IdentityService;
import com.hiking.gymsaas.device.service.impl.*;
import java.net.*;
import java.net.http.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.*;

@SpringBootTest(properties={"app.studio.enabled=true","app.studio.protocol=true","app.wechat.app-id=studio-test",
        "app.studio.initial-ms=3600000","device.events.initial-delay-ms=3600000"},
        webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("mock-demo")
@EnabledIfEnvironmentVariable(named="FOUNDATION_DB_URL",matches=".+")
class StudioProtocolIntegrationTest {
    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) {
        FoundationTestProperties.configure(registry);
        registry.add("app.security.dev.enabled", () -> "false");
        registry.add("app.security.dev.key", () -> "");
        registry.add("app.studio.pin-key", () -> UUID.randomUUID().toString());
    }
    @org.springframework.test.context.bean.override.mockito.MockitoBean
    com.hiking.gymsaas.account.service.WechatSoterClient wechat;
    @Autowired JdbcTemplate db;
    @Autowired ObjectMapper json;
    @Autowired com.hiking.gymsaas.booking.service.impl.AttendanceJob attendance;
    @Autowired StudioGateway gateway;
    @Autowired StudioProtocol protocol;
    @Autowired JwtTokens tokens;
    @Autowired IdentityService identities;
    @Autowired DevEventServiceImpl events;
    @LocalServerPort int port;
    HttpClient http=HttpClient.newHttpClient();
    String admin,customer,path,gatePath,scan;
    long gate,store,order;

    private JsonNode post(String path,String token,Map<String,?> input,int status) throws Exception {
        var request=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+"/api/v1"+path))
            .header("Authorization","Bearer "+token).header("Content-Type","application/json")
            .header("Idempotency-Key",UUID.randomUUID().toString())
            .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(input))).build();
        var answer=http.send(request,HttpResponse.BodyHandlers.ofString());
        assertEquals(status,answer.statusCode(),path);
        return json.readTree(answer.body()).path("data");
    }

    private long id(String sql,Object... args) { return db.queryForObject(sql,Long.class,args); }
    private String value(String sql,Object... args) { return db.queryForObject(sql,String.class,args); }

    @BeforeEach void prepare() throws Exception {
        scan=UUID.randomUUID().toString();
        long merchant=id("INSERT INTO merchant(name) VALUES(?) RETURNING id",scan);
        long a=id("INSERT INTO admin_user(merchant_id,username,password_hash,role,permissions) VALUES(?,?,'disabled','ADMIN','[]') RETURNING id",merchant,scan.substring(0,12));
        long u=id("INSERT INTO customer_user(wx_app_id,openid) VALUES('studio-test',?) RETURNING id",scan);
        admin=tokens.issue(identities.load(Identity.Type.ADMIN,a));
        customer=tokens.issue(identities.load(Identity.Type.CUSTOMER,u));
        store=id("""
            INSERT INTO store(merchant_id,name,address,images,open_time,close_time,capacity,is_24h,status,light_mode)
            VALUES(?,'studio','test','[]','00:00:00','00:00:00',10,true,'OPEN','AUTO') RETURNING id
            """,merchant);
        for (String type:List.of("LOCK","CAMERA","LIGHT")) {
            long device=id("""
                INSERT INTO device(merchant_id,store_id,name,device_type,direction,provider,provider_account_ref,
                  provider_device_id,scan_code,capabilities,online_status) VALUES(?,?,?,?,?,'MOCK',?,?,?,
                  jsonb_build_object('remoteOpen',true,'switch',true),'ONLINE') RETURNING id
                """,merchant,store,type,type,type.equals("LOCK")?"ENTRY":type.equals("CAMERA")?"INDOOR":"ENVIRONMENT",
                    scan,type,type.equals("LOCK")?scan:null);
            if (type.equals("LOCK")) gate=device;
        }
        gatePath="/admin/studio/"+store+"/devices/"+gate;
        long slot=id("""
            INSERT INTO store_slot(merchant_id,store_id,start_at,end_at,capacity,price_cent)
            VALUES(?,?,LOCALTIMESTAMP(3)+INTERVAL '10 minutes',LOCALTIMESTAMP(3)+INTERVAL '70 minutes',10,1000) RETURNING id
            """,merchant,store);
        order=post("/app/orders",customer,Map.of("slotId",Long.toString(slot),"benefitType","TIME_FEE"),201).path("id").asLong();
        path="/app/orders/"+order;
        post(path+"/mock-payment",customer,Map.of(),200);
        post(path+"/studio-password",customer,Map.of(),404);
        db.update("UPDATE booking_order SET start_at=LOCALTIMESTAMP(3)-INTERVAL '1 minute',pay_deadline=LOCALTIMESTAMP(3)-INTERVAL '1 minute' WHERE id=?",order);
        db.update("UPDATE credential_window SET valid_from=LOCALTIMESTAMP(3)-INTERVAL '1 minute' WHERE store_id=?",store);
        gateway.dispatch();
        assertEquals("ACTIVE",value("SELECT state FROM simulator_pass WHERE order_id=?",order));
    }

    @Test void classroomAcceptsOnlyOneSignedChallengeWithDevLoginDisabled() throws Exception {
        post("/dev/auth/customer-login",admin,Map.of(),404);
        org.mockito.Mockito.when(wechat.enabled()).thenReturn(true);
        var challenge=post(path+"/soter/challenge",customer,Map.of("scanCode",scan),200).required("challenge").asText();
        String original=json.writeValueAsString(Map.of("raw",challenge));
        var proof=Map.of("scanCode",scan,"resultJSON",original,"resultJSONSignature","signed");
        org.mockito.Mockito.when(wechat.verify(scan,original,"signed")).thenReturn(true);
        var op=post(path+"/soter/open",customer,proof,202);
        post(path+"/soter/open",customer,proof,403);
        org.mockito.Mockito.verify(wechat).verify(scan,original,"signed");
        gateway.dispatch();
        events.recoverEvents();
        assertEquals("SUCCEEDED",value("SELECT status FROM device_operation WHERE id=?",op.required("id").asLong()));
        assertEquals(1,id("SELECT COUNT(*) FROM device_operation WHERE order_id=? AND action='OPEN'",order));
    }

    @Test void failedWechatVerificationConsumesTheChallengeWithoutOpening() throws Exception {
        org.mockito.Mockito.when(wechat.enabled()).thenReturn(true);
        var challenge=post(path+"/soter/challenge",customer,Map.of("scanCode",scan),200).required("challenge").asText();
        String original=json.writeValueAsString(Map.of("raw",challenge));
        var proof=Map.of("scanCode",scan,"resultJSON",original,"resultJSONSignature","bad");
        post(path+"/soter/open",customer,proof,403);
        post(path+"/soter/open",customer,proof,403);
        org.mockito.Mockito.verify(wechat).verify(scan,original,"bad");
        assertEquals(0,id("SELECT COUNT(*) FROM device_operation WHERE order_id=? AND action='OPEN'",order));
    }

    @Test void absenceWaitsForLateEvidenceAndDeductsOnce() {
        db.update("UPDATE booking_order SET start_at=LOCALTIMESTAMP(3)-INTERVAL '61 minutes',pay_deadline=LOCALTIMESTAMP(3)-INTERVAL '61 minutes',end_at=LOCALTIMESTAMP(3)-INTERVAL '1 minute' WHERE id=?",order);
        gateway.dispatch();
        attendance.run();
        assertEquals("NO_SHOW_PENDING",value("SELECT status FROM booking_order WHERE id=?",order));
        assertEquals(0,id("SELECT COUNT(*) FROM credit_event WHERE order_id=?",order));
        db.update("UPDATE device SET created_at=LOCALTIMESTAMP(3)-INTERVAL '2 hours' WHERE id=?",gate);
        db.update("UPDATE booking_order SET end_at=LOCALTIMESTAMP(3)-INTERVAL '6 minutes',no_show_check_at=LOCALTIMESTAMP(3)-INTERVAL '1 minute' WHERE id=?",order);
        attendance.run();
        attendance.run();
        assertEquals("NO_SHOW",value("SELECT status FROM booking_order WHERE id=?",order));
        assertEquals(-10,id("SELECT SUM(score_delta) FROM credit_event WHERE order_id=?",order));
    }

    @Test void httpOpenReceiptDeduplicatesAndRevokesAfterSettlement() throws Exception {
        post("/simulator/events/10004",admin,Map.of(),403);
        assertEquals(4,protocol.list().size());
        assertThrows(IllegalArgumentException.class,()->protocol.decrypt(10004,"garbage"));
        assertThrows(IllegalArgumentException.class,()->protocol.subscribe(10004,"http://localhost/invalid"));
        var operation=post(path+"/open-requests",customer,Map.of("scanCode",scan,"startVisitOnSuccess",true),202);
        assertEquals("PENDING",operation.path("status").asText());
        gateway.dispatch();
        events.recoverEvents();
        long op=operation.path("id").asLong();
        assertEquals("SUCCEEDED",value("SELECT status FROM device_operation WHERE id=?",op));
        long visit=id("SELECT entry_visit_guard FROM device_operation WHERE id=?",op);
        db.update("UPDATE simulator_delivery SET state='WAITING',due_at=clock_timestamp() WHERE device_id=? AND msg_type=10004",gate);
        gateway.dispatch();
        assertEquals(1,id("SELECT COUNT(*) FROM device_event WHERE device_id=? AND event_type='OPEN_RESULT' AND processing_status='PROCESSED'",gate));
        assertEquals(1,id("SELECT COUNT(*) FROM visit_session WHERE store_id=?",store));
        assertEquals(1,id("SELECT COUNT(*) FROM device_operation WHERE store_id=? AND action='LIGHT_ON' AND status='SUCCEEDED'",store));
        db.update("UPDATE visit_session SET entry_at=LOCALTIMESTAMP(3)-INTERVAL '20 minutes' WHERE id=?",visit);
        db.update("UPDATE store SET message_health='HEALTHY',last_message_observed_at=LOCALTIMESTAMP(3),last_human_alarm_at=LOCALTIMESTAMP(3)-INTERVAL '16 minutes',observation_since=LOCALTIMESTAMP(3)-INTERVAL '17 minutes' WHERE id=?",store);
        attendance.run();
        assertEquals(1,id("SELECT COUNT(*) FROM review_task WHERE visit_id=? AND category='SUSPECTED_EXIT'",visit));
        assertEquals("IN_STORE",value("SELECT status FROM visit_session WHERE id=?",visit));
        db.update("UPDATE visit_session SET entry_at=LOCALTIMESTAMP(3)-INTERVAL '1 second' WHERE id=?",visit);
        post("/app/visits/"+visit+"/finish",customer,Map.of(),200);
        gateway.dispatch();
        assertEquals("REVOKED",value("SELECT state FROM simulator_pass WHERE order_id=?",order));
        post(path+"/studio-password",customer,Map.of(),404);
    }

    @Test void pinIsSingleUseOfflineBlocksAndCameraDoesNotCountOccupants() throws Exception {
        String code=post(path+"/studio-password",customer,Map.of(),200).path("password").asText();
        assertTrue(code.matches("[0-9]{6}"));
        post(gatePath,admin,Map.of("event","LOW_BATTERY"),200);
        post(gatePath,admin,Map.of("event","OFFLINE"),200);
        gateway.dispatch();
        assertEquals(9,id("SELECT battery_percent FROM device WHERE id=?",gate));
        assertEquals("OFFLINE",value("SELECT online_status FROM device WHERE id=?",gate));
        post(path+"/open-requests",customer,Map.of("scanCode",scan),409);
        var input=Map.of("event","PIN","code","67#"+code);
        post(gatePath,admin,input,409);
        post(gatePath,admin,Map.of("event","ONLINE"),200);
        gateway.dispatch();
        post(gatePath,admin,input,200);
        post(gatePath,admin,input,409);
        gateway.dispatch();
        assertEquals(1,id("SELECT COUNT(*) FROM visit_session WHERE store_id=?",store));
        assertEquals("REVOKED",value("SELECT state FROM simulator_pass WHERE order_id=?",order));
        assertEquals(0,id("SELECT COUNT(*) FROM simulator_delivery WHERE device_id=? AND body ??| array['tmpPwd','password']",gate));
    }

    @Test void failedDeliveryIsRetriedTwiceAndRetainedForReview() throws Exception {
        post(gatePath,admin,Map.of("event","DOOR_LEFT_OPEN"),200);
        db.update("UPDATE simulator_delivery SET msg_type=10006 WHERE device_id=? AND state='WAITING'",gate);
        for (int i=0;i<3;i++) {
            db.update("UPDATE simulator_delivery SET due_at=clock_timestamp() WHERE device_id=? AND state='WAITING'",gate);
            gateway.dispatch();
        }
        assertEquals(1,id("SELECT COUNT(*) FROM simulator_delivery WHERE device_id=? AND state='FAILED' AND attempts=3",gate));
        assertEquals(1,id("SELECT COUNT(*) FROM review_task WHERE store_id=? AND business_key LIKE 'DELIVERY:%'",store));
        assertTrue(protocol.call("subscription/error/record/list/page",Map.of("msgType","10006"),0).size()>=1);
        db.update("UPDATE simulator_delivery SET msg_type=10005 WHERE device_id=? AND state='FAILED'",gate);
        post(gatePath,admin,Map.of("event","RETRY"),200);
        gateway.dispatch();
        assertEquals(1,id("SELECT COUNT(*) FROM review_task WHERE store_id=? AND category='DOOR_LEFT_OPEN'",store));
        db.update("UPDATE booking_order SET start_at=LOCALTIMESTAMP(3)+INTERVAL '1 minute' WHERE id=?",order);
        post("/admin/studio/"+store+"/observe",admin,Map.of("gateId",Long.toString(gate),"person",true),200);
        gateway.dispatch();
        assertEquals(1,id("SELECT COUNT(*) FROM review_task WHERE store_id=? AND category='SUSPECTED_INTRUSION'",store));
        assertEquals(0,id("SELECT COUNT(*) FROM visit_session WHERE store_id=?",store));
    }
}
