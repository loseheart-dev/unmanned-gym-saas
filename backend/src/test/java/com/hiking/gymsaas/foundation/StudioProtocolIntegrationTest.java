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
    @Autowired com.hiking.gymsaas.device.mapper.AccessMapper access;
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

    private JsonNode get(String path,String token) throws Exception {
        var request=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+"/api/v1"+path))
            .header("Authorization","Bearer "+token).GET().build();
        var answer=http.send(request,HttpResponse.BodyHandlers.ofString());
        assertEquals(200,answer.statusCode(),path);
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
        assertEquals(1,id("SELECT count(*) FROM booking_order o JOIN credential_window w ON w.store_id=o.store_id "
                +"WHERE o.id=? AND w.valid_from=o.start_at-INTERVAL '5 minutes' AND w.valid_to=o.end_at",order));
        // Move the test clock into the early-entry interval, retaining the exact window written by payment.
        db.update("UPDATE booking_order SET start_at=LOCALTIMESTAMP(3)+INTERVAL '4 minutes',pay_deadline=LOCALTIMESTAMP(3) WHERE id=?",order);
        db.update("UPDATE credential_window SET valid_from=(SELECT start_at-INTERVAL '5 minutes' FROM booking_order WHERE id=?) WHERE store_id=?",order,store);
        gateway.dispatch();
        assertEquals("ACTIVE",value("SELECT state FROM simulator_pass WHERE order_id=?",order));
    }

    @Test void bookingImmediatelyAfterCheckoutStillGetsANewWindow() throws Exception {
        var operation=post(path+"/open-requests",customer,Map.of("scanCode",scan,"startVisitOnSuccess",true),202);
        gateway.dispatch();
        long visit=id("SELECT entry_visit_guard FROM device_operation WHERE id=?",operation.required("id").asLong());
        post("/app/visits/"+visit+"/finish",customer,Map.of(),200);
        assertEquals(1,id("SELECT count(*) FROM device_operation WHERE order_id=? AND action='SYNC_CREDENTIAL' AND status='PENDING'",order));
        long slot=id("""
            INSERT INTO store_slot(merchant_id,store_id,start_at,end_at,capacity,price_cent)
            SELECT merchant_id,id,LOCALTIMESTAMP(3)+INTERVAL '2 hours',LOCALTIMESTAMP(3)+INTERVAL '3 hours',10,1000
              FROM store WHERE id=? RETURNING id
            """,store);
        long next=post("/app/orders",customer,Map.of("slotId",""+slot,"benefitType","TIME_FEE"),201).path("id").asLong();
        post("/app/orders/"+next+"/mock-payment",customer,Map.of(),200);
        assertEquals("QUEUED",value("SELECT state FROM simulator_pass WHERE order_id=?",next));
        assertEquals("OUTSIDE_ACCESS_WINDOW",get("/app/orders/"+next+"/access",customer).path("unavailableReason").asText());
        post("/app/orders/"+next+"/open-requests",customer,Map.of("scanCode",scan),409);
        post("/app/orders/"+next+"/studio-password",customer,Map.of(),404);
        assertEquals(1,id("""
            SELECT count(*) FROM credential_window w JOIN access_credential c ON c.id=w.credential_id AND c.generation=w.generation
              WHERE c.device_id=? AND w.basis_order_ids=jsonb_build_array(?::text)
            """,gate,Long.toString(next)));
    }

    @Test void earlyEntryBoundariesAndLockSpecificRevocation() throws Exception {
        var o=access.orderForRead(order);
        var start=o.getStartAt().minusMinutes(5);
        assertNull(access.activeGrant(store,o.getUserId(),order,gate,start.minusNanos(1_000_000)));
        assertNotNull(access.activeGrant(store,o.getUserId(),order,gate,start));
        assertNull(access.activeGrant(store,o.getUserId(),order,gate,o.getEndAt()));
        assertTrue(get(path+"/access",customer).path("studioPasswordAvailable").asBoolean());
        db.update("UPDATE booking_order SET start_at=LOCALTIMESTAMP(3)+INTERVAL '6 minutes' WHERE id=?",order);
        assertEquals("OUTSIDE_ACCESS_WINDOW",get(path+"/access",customer).path("unavailableReason").asText());
        post(path+"/open-requests",customer,Map.of("scanCode",scan),409);
        post(path+"/studio-password",customer,Map.of(),404);
        db.update("UPDATE booking_order SET start_at=? WHERE id=?",o.getStartAt(),order);
        db.update("UPDATE device SET online_status='OFFLINE' WHERE id=?",gate);
        assertEquals("DEVICE_OFFLINE",get(path+"/access",customer).path("unavailableReason").asText());
        db.update("UPDATE device SET online_status='ONLINE' WHERE id=?",gate);
        db.update("UPDATE store SET admission_paused=true WHERE id=?",store);
        assertEquals("ADMISSION_PAUSED",get(path+"/access",customer).path("unavailableReason").asText());
        db.update("UPDATE store SET admission_paused=false WHERE id=?",store);
        long pass=id("SELECT id FROM simulator_pass WHERE order_id=?",order);
        post(gatePath+"/passes/"+pass+"/revoke",admin,Map.of(),200);
        assertEquals("ACCESS_REVOKED",get(path+"/access",customer).path("unavailableReason").asText());
        String other=UUID.randomUUID().toString();
        long second=id("""
            INSERT INTO device(merchant_id,store_id,name,device_type,direction,provider,provider_account_ref,
              provider_device_id,scan_code,capabilities,online_status)
            SELECT merchant_id,store_id,'Side','LOCK','ENTRY','MOCK',provider_account_ref,'Side',?,capabilities,'ONLINE'
              FROM device WHERE id=? RETURNING id
            """,other,gate);
        long credential=id("""
            INSERT INTO access_credential(merchant_id,store_id,user_id,device_id,credential_type,generation,observed_generation,observed_status)
            SELECT merchant_id,store_id,user_id,?,'QR',1,1,'ACTIVE' FROM booking_order WHERE id=? RETURNING id
            """,second,order);
        db.update("""
            INSERT INTO credential_window(merchant_id,store_id,user_id,credential_id,generation,valid_from,valid_to,basis_order_ids)
            SELECT merchant_id,store_id,user_id,?,1,valid_from,valid_to,basis_order_ids FROM credential_window WHERE store_id=?
            """,credential,store);
        gateway.grant(second,order);
        gateway.dispatch();
        var status=get(path+"/access",customer);
        assertTrue(status.path("canRequestOpen").asBoolean());
        assertTrue(status.path("studioPasswordAvailable").asBoolean());
        post(path+"/open-requests",customer,Map.of("scanCode",scan),409);
        assertEquals(order,get("/app/access-points/"+other,customer).path("orderId").asLong());
        post(path+"/open-requests",customer,Map.of("scanCode",other),202);
    }

    @Test void reissueIsScopedAndCannotReviveOldEvidence() throws Exception {
        long pass=id("SELECT id FROM simulator_pass WHERE order_id=?",order);
        String route=gatePath+"/passes/"+pass;
        String oldPin=post(path+"/studio-password",customer,Map.of(),200).path("password").asText();
        var previous=post(path+"/open-requests",customer,Map.of("scanCode",scan),202).path("id").asText();
        gateway.dispatch();
        assertTrue(get("/app/device-operations/"+previous,customer).path("canConfirmEntry").asBoolean());
        post(route+"/revoke",admin,Map.of(),200);
        post(route+"/reissue",admin,Map.of(),409);
        gateway.dispatch();
        assertTrue(get(gatePath,admin).at("/passes/0/canReissue").asBoolean());
        post(route+"/reissue",customer,Map.of(),403);
        long foreign=id("INSERT INTO merchant(name) VALUES(?) RETURNING id",scan+"foreign");
        long outsider=id("INSERT INTO admin_user(merchant_id,username,password_hash,role,permissions) VALUES(?,?,'disabled','ADMIN','[]') RETURNING id",foreign,scan.substring(5,17));
        post(route+"/reissue",tokens.issue(identities.load(Identity.Type.ADMIN,outsider)),Map.of(),404);
        post(route.replace("/"+store+"/devices","/"+(store+10000)+"/devices")+"/reissue",admin,Map.of(),404);
        long operator=id("INSERT INTO admin_user(merchant_id,username,password_hash,role,permissions) SELECT merchant_id,?,'disabled','OPERATOR','[]' FROM store WHERE id=? RETURNING id",scan.substring(10,22),store);
        post(route+"/reissue",tokens.issue(identities.load(Identity.Type.ADMIN,operator)),Map.of(),403);
        db.update("UPDATE merchant_customer SET blocked=true WHERE user_id=(SELECT user_id FROM booking_order WHERE id=?)",order);
        post(route+"/reissue",admin,Map.of(),409);
        assertEquals("MERCHANT_BLOCKED",get(path+"/access",customer).path("unavailableReason").asText());
        db.update("UPDATE merchant_customer SET blocked=false WHERE user_id=(SELECT user_id FROM booking_order WHERE id=?)",order);
        try(var pool=java.util.concurrent.Executors.newFixedThreadPool(2)) {
            java.util.concurrent.Callable<Long> submit=()->post(route+"/reissue",admin,Map.of(),200).required("passId").asLong();
            var a=pool.submit(submit);
            var b=pool.submit(submit);
            assertEquals(a.get(),b.get());
            assertNotEquals(pass,a.get());
        }
        assertEquals(1,id("SELECT count(*) FROM business_event WHERE target_id=? AND event_type='STUDIO_PASS_REISSUED'",gate));
        assertEquals("ACCESS_PENDING",get(path+"/access",customer).path("unavailableReason").asText());
        post(path+"/open-requests",customer,Map.of("scanCode",scan),409);
        post(path+"/studio-password",customer,Map.of(),404);
        gateway.dispatch();
        db.update("UPDATE simulator_delivery SET state='WAITING',due_at=clock_timestamp() WHERE device_id=? AND msg_type=10007",gate);
        gateway.dispatch();
        assertEquals("REVOKED",value("SELECT state FROM simulator_pass WHERE id=?",pass));
        assertEquals("ACTIVE",value("SELECT state FROM simulator_pass WHERE replaces_id=?",pass));
        assertEquals(1,get(gatePath,admin).path("passes").size());
        assertTrue(get(path+"/access",customer).path("canRequestOpen").asBoolean());
        assertNotEquals(oldPin,post(path+"/studio-password",customer,Map.of(),200).path("password").asText());
        post(gatePath,admin,Map.of("event","PIN","code","67#"+oldPin),409);
        assertFalse(get("/app/device-operations/"+previous,customer).path("canConfirmEntry").asBoolean());
        post("/app/visits",customer,Map.of("orderId",""+order,"operationId",previous),409);
        var op=post(path+"/open-requests",customer,Map.of("scanCode",scan),202).required("id").asText();
        assertNotEquals(previous,op);
        gateway.dispatch();
        var visit=post("/app/visits",customer,Map.of("orderId",""+order,"operationId",op),201);
        assertEquals("IN_STORE",visit.required("status").asText());
        assertEquals(1,id("SELECT count(*) FROM visit_session v JOIN booking_order o ON o.id=v.last_order_id WHERE o.id=? AND v.entry_at<o.start_at AND v.authorized_end_at=o.end_at",order));
        post(route+"/reissue",admin,Map.of(),409);
    }

    @Test void expiredOrCancelledOrdersCannotBeReissued() throws Exception {
        String route=gatePath+"/passes/"+id("SELECT id FROM simulator_pass WHERE order_id=?",order);
        post(route+"/revoke",admin,Map.of(),200);
        gateway.dispatch();
        db.update("UPDATE booking_order SET start_at=LOCALTIMESTAMP(3)-INTERVAL '1 hour',pay_deadline=LOCALTIMESTAMP(3)-INTERVAL '1 hour',end_at=LOCALTIMESTAMP(3) WHERE id=?",order);
        post(route+"/reissue",admin,Map.of(),409);
        db.update("UPDATE booking_order SET end_at=LOCALTIMESTAMP(3)+INTERVAL '1 hour',status='CANCELLED',capacity_held=false WHERE id=?",order);
        post(route+"/reissue",admin,Map.of(),409);
        assertEquals(1,id("SELECT count(*) FROM simulator_pass WHERE order_id=?",order));
    }

    @Test void revocationBlocksPinAndScanWithoutCancellingOrder() throws Exception {
        long pass=id("SELECT id FROM simulator_pass WHERE order_id=?",order);
        String code=post(path+"/studio-password",customer,Map.of(),200).path("password").asText();
        String revoke=gatePath+"/passes/"+pass+"/revoke";
        post(revoke,admin,Map.of(),200);
        post(revoke,admin,Map.of(),409);
        post(path+"/studio-password",customer,Map.of(),404);
        post(gatePath,admin,Map.of("event","PIN","code","67#"+code),409);
        post(path+"/open-requests",customer,Map.of("scanCode",scan),409);
        gateway.dispatch();
        assertEquals("REVOKED",value("SELECT state FROM simulator_pass WHERE order_id=?",order));
        assertEquals("RESERVED",value("SELECT status FROM booking_order WHERE id=?",order));
    }

    @Test void scanRequiresReceiptBeforeConfirmation() throws Exception {
        post("/dev/auth/customer-login",admin,Map.of(),404);
        var op=post(path+"/open-requests",customer,Map.of("scanCode",scan),202);
        assertEquals("PENDING",op.required("status").asText());
        assertFalse(op.required("canConfirmEntry").asBoolean());
        gateway.dispatch();
        events.recoverEvents();
        assertEquals("SUCCEEDED",value("SELECT status FROM device_operation WHERE id=?",op.required("id").asLong()));
        assertEquals(0,id("SELECT COUNT(*) FROM visit_session WHERE store_id=?",store));
        var state=post("/admin/studio/"+store+"/observe",admin,Map.of("gateId",Long.toString(gate)),200);
        assertEquals(order,state.at("/events/0/orderId").asLong());
        assertEquals("SUCCEEDED",state.at("/events/0/status").asText());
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
