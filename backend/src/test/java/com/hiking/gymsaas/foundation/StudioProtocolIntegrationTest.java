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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.*;

@SpringBootTest(properties={"APP_STUDIO_QUICK_TEST_ENABLED=true","app.studio.enabled=true","app.studio.protocol=true","app.wechat.app-id=studio-test",
        "app.studio.initial-ms=3600000","device.events.initial-delay-ms=3600000"},
        webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("mock-demo")
@EnabledIfEnvironmentVariable(named="FOUNDATION_DB_URL",matches=".+")
class StudioProtocolIntegrationTest {
    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) {
        FoundationTestProperties.configure(registry);
        registry.add("app.security.dev.enabled", () -> "false");
        registry.add("app.phone.lookup-key", () -> java.util.Base64.getEncoder().encodeToString(new byte[32]));
        registry.add("app.security.dev.key", () -> "");
        registry.add("app.studio.pin-key", () -> UUID.randomUUID().toString());
    }
    @Autowired com.hiking.gymsaas.device.mapper.AccessMapper access;
    @Autowired com.hiking.gymsaas.device.mapper.DeviceEventMapper deviceEvents;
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

    @Test void quickTestsRespectAccessAndLeaveOrdinaryBookingsIntact() throws Exception {
        long merchant=id("SELECT merchant_id FROM store WHERE id=?",store);
        long user=id("SELECT user_id FROM booking_order WHERE id=?",order);
        long outsider=id("INSERT INTO customer_user(wx_app_id,openid) VALUES('studio-test',?) RETURNING id",scan+"x");
        long operator=id("""
            INSERT INTO admin_user(merchant_id,username,password_hash,role,permissions)
              VALUES(?,?,'disabled','OPERATOR','["DEVICE_CONTROL"]') RETURNING id
            """,merchant,scan.substring(0,12)+"o");
        String base="/admin/studio/"+store+"/quick-tests";
        String staff=tokens.issue(identities.load(Identity.Type.ADMIN,operator));
        var input=Map.of("userId",""+user,"gateId",""+gate,"scenario","ENTRY");
        post(base,staff,input,403);
        post(base,customer,input,403);
        post(base,admin,Map.of("userId",""+outsider,"gateId",""+gate,"scenario","ENTRY"),404);
        post(base,admin,Map.of("userId",""+user,"gateId",""+(gate+1),"scenario","ENTRY"),404);
        post(base,admin,input,409);
        post(base+"/"+order+"/clear",admin,Map.of(),404);
        assertEquals(1,get(base,admin).path("members").size());
        assertTrue(get(base,admin).path("tests").isEmpty());
        assertEquals(order,get("/app/access-points/"+scan,customer).path("orderId").asLong());
        db.update("INSERT INTO merchant_customer(merchant_id,user_id) VALUES(?,?)",merchant,outsider);
        String testId=post(base,admin,Map.of("userId",""+outsider,"gateId",""+gate,"scenario","ENTRY"),200)
                .required("orderId").textValue();
        var ordinary=post(path+"/open-requests",customer,Map.of("scanCode",scan,"startVisitOnSuccess",true),202);
        gateway.dispatch();
        long visit=id("SELECT entry_visit_guard FROM device_operation WHERE id=?",ordinary.required("id").asLong());
        db.update("UPDATE admin_user SET store_scope='[]' WHERE merchant_id=?",merchant);
        post(base+"/"+testId+"/clear",admin,Map.of(),404);
        db.update("UPDATE admin_user SET store_scope=jsonb_build_array(?::bigint) WHERE merchant_id=?",store,merchant);
        post(base+"/"+testId+"/clear",admin,Map.of(),200);
        post(base+"/"+testId+"/clear",admin,Map.of(),404);
        assertEquals("REVOKED",value("SELECT observed_status FROM access_credential WHERE user_id=? AND device_id=?",outsider,gate));
        assertEquals("IN_STORE",value("SELECT status FROM visit_session WHERE id=?",visit));
        assertEquals("IN_USE",value("SELECT status FROM booking_order WHERE id=?",order));
        db.update("UPDATE admin_user SET store_scope='[]' WHERE merchant_id=?",merchant);
        post(base,admin,input,404);
    }

    @Test void quickTestLightsCannotReplaceOrdinaryTasksOrTargetRealDevices() throws Exception {
        long merchant=id("SELECT merchant_id FROM store WHERE id=?",store);
        long user=id("INSERT INTO customer_user(wx_app_id,openid) VALUES('studio-test',?) RETURNING id",scan+"lights");
        db.update("INSERT INTO merchant_customer(merchant_id,user_id) VALUES(?,?)",merchant,user);
        String token=tokens.issue(identities.load(Identity.Type.CUSTOMER,user));
        String base="/admin/studio/"+store+"/quick-tests";
        var input=Map.of("userId",""+user,"gateId",""+gate,"scenario","ENTRY");
        long generation=id("SELECT light_generation FROM store WHERE id=?",store);
        long ordinary=id("""
            INSERT INTO device_operation(merchant_id,store_id,device_id,operation_no,action,generation,business_key,request_summary)
            SELECT merchant_id,store_id,id,gen_random_uuid()::text,'LIGHT_OFF',?,gen_random_uuid()::text,
              '{"source":"VISIT","provider":"MOCK","visitId":"0"}' FROM device WHERE store_id=? AND device_type='LIGHT'
            RETURNING id
            """,generation,store);
        long real=id("""
            INSERT INTO device(merchant_id,store_id,name,device_type,direction,provider,provider_account_ref,
              provider_device_id,capabilities,online_status) VALUES(?,?,'other','LIGHT','ENVIRONMENT','EZVIZ',
              ?,'other','{"switch":true}','ONLINE') RETURNING id
            """,merchant,store,scan);
        post(base,admin,input,404);
        assertTrue(get(base,admin).path("tests").isEmpty());
        db.update("UPDATE device SET status='DISABLED' WHERE id=?",real);
        String root=post(base,admin,input,200).required("orderId").textValue();
        gateway.dispatch();
        // Device inventory can change between booking, scanning, and checkout.
        db.update("UPDATE device SET status='ACTIVE' WHERE id=?",real);
        var op=post("/app/orders/"+root+"/open-requests",token,Map.of("scanCode",scan),202);
        gateway.dispatch();
        var visit=post("/app/visits",token,Map.of("orderId",root,"operationId",op.required("id").asText()),201)
                .required("id").asText();
        long light=id("""
            SELECT id FROM device_operation WHERE store_id=? AND action='LIGHT_ON'
              AND request_summary->>'visitId'=? AND request_summary->>'provider'='MOCK'
            """,store,visit);
        assertEquals(1,deviceEvents.applyMockLight(light));
        assertEquals("SUCCEEDED",value("SELECT status FROM device_operation WHERE id=?",light));
        assertEquals(0,deviceEvents.applyMockLight(ordinary));
        db.update("""
            UPDATE store SET message_health='HEALTHY',last_human_alarm_at=LOCALTIMESTAMP(3)-INTERVAL '20 minutes',
              last_message_observed_at=LOCALTIMESTAMP(3) WHERE id=?
            """,store);
        post("/app/visits/"+visit+"/finish",token,Map.of(),200);
        assertEquals(1,id("SELECT count(*) FROM device_operation WHERE store_id=? AND action='LIGHT_OFF' AND request_summary->>'visitId'=?",store,visit));
        post(base+"/"+root+"/clear",admin,Map.of(),200);
        assertEquals(0,id("SELECT count(*) FROM device_operation WHERE device_id=?",real));
        assertEquals(generation,id("SELECT light_generation FROM store WHERE id=?",store));
        assertEquals("PENDING",value("SELECT status FROM device_operation WHERE id=?",ordinary));
        assertTrue(lit());
        assertEquals(1,deviceEvents.applyMockLight(ordinary));
        assertEquals("SUCCEEDED",value("SELECT status FROM device_operation WHERE id=?",ordinary));
    }

    private boolean lit() throws Exception {
        return post("/admin/studio/"+store+"/observe",admin,Map.of("gateId",""+gate),200)
                .required("status").required("lit").asBoolean();
    }

    private long addStudioMember(String suffix) {
        long user=id("INSERT INTO customer_user(wx_app_id,openid) VALUES('studio-test',?) RETURNING id",scan+suffix);
        db.update("INSERT INTO merchant_customer(merchant_id,user_id) SELECT merchant_id,? FROM store WHERE id=?",user,store);
        return user;
    }

    @Test void cleanupRestoresOnlyTestLightingAfterLastOccupantLeaves() throws Exception {
        String base="/admin/studio/"+store+"/quick-tests";
        var first=post(base,admin,Map.of("userId",""+addStudioMember("first"),"gateId",""+gate,"scenario","ENDING"),200);
        events.recoverEvents();
        assertTrue(lit());
        var second=post(base,admin,Map.of("userId",""+addStudioMember("second"),"gateId",""+gate,"scenario","OVERTIME"),200);
        events.recoverEvents();
        post(base+"/"+second.required("orderId").asText()+"/clear",admin,Map.of(),200);
        assertTrue(lit());
        post(base+"/"+first.required("orderId").asText()+"/clear",admin,Map.of(),200);
        assertFalse(lit());
        assertEquals(1,id("SELECT count(*) FROM device_operation WHERE store_id=? AND action='LIGHT_OFF' AND status='SUCCEEDED'",store));
        // A manual simulator command predating the test must remain in effect.
        post("/admin/studio/"+store+"/light",admin,Map.of("gateId",""+gate,"on",true),200);
        var third=post(base,admin,Map.of("userId",""+addStudioMember("third"),"gateId",""+gate,"scenario","ENDING"),200);
        events.recoverEvents();
        post(base+"/"+third.required("orderId").asText()+"/clear",admin,Map.of(),200);
        assertTrue(lit());
    }

    @ParameterizedTest
    @CsvSource({"DUPLICATE_EVENT,ONLINE", "SUCCESS,OFFLINE"})
    void cleanupRestoresSuccessfulMockLightsButKeepsOrdinaryOccupantsLit(String scenario,String online) throws Exception {
        String base="/admin/studio/"+store+"/quick-tests";
        db.update("UPDATE device SET mock_scenario=?,online_status=? WHERE store_id=? AND device_type='LIGHT'",
                scenario,online,store);
        var test=post(base,admin,Map.of("userId",""+addStudioMember("solo"),"gateId",""+gate,"scenario","ENDING"),200);
        events.recoverEvents();
        assertTrue(lit());
        post(base+"/"+test.required("orderId").asText()+"/clear",admin,Map.of(),200);
        assertFalse(lit());

        post(path+"/open-requests",customer,Map.of("scanCode",scan,"startVisitOnSuccess",true),202);
        gateway.dispatch();
        events.recoverEvents();
        assertEquals("IN_USE",value("SELECT status FROM booking_order WHERE id=?",order));
        assertTrue(lit());
        var shared=post(base,admin,Map.of("userId",""+addStudioMember("shared"),"gateId",""+gate,"scenario","ENDING"),200);
        events.recoverEvents();
        post(base+"/"+shared.required("orderId").asText()+"/clear",admin,Map.of(),200);
        assertTrue(lit());
        assertEquals(1,id("SELECT count(*) FROM visit_session WHERE store_id=? AND status='IN_STORE'",store));
        assertEquals(1,id("SELECT count(*) FROM device_operation WHERE store_id=? AND action='LIGHT_OFF' AND status='SUCCEEDED'",store));
    }

    @ParameterizedTest
    @CsvSource({"WAITING,0,0", "RUNNING,3,3"})
    void cleanupRetiresPinPushAndAcceptsLateReceiptWithoutEntry(String state,int attempts,int minutes) throws Exception {
        String base="/admin/studio/"+store+"/quick-tests";
        long user=addStudioMember("pin");
        String token=tokens.issue(identities.load(Identity.Type.CUSTOMER,user));
        long root=post(base,admin,Map.of("userId",""+user,"gateId",""+gate,"scenario","ENTRY"),200)
                .required("orderId").asLong();
        gateway.dispatch();
        String pin=post("/app/orders/"+root+"/studio-password",token,Map.of(),200).required("password").asText();
        post(gatePath,admin,Map.of("event","PIN","code","67#"+pin),200);
        long delivery=id("""
            UPDATE simulator_delivery SET state=?,attempts=?,
              body=body||jsonb_build_object('monoAt',LOCALTIMESTAMP(3) - ? * INTERVAL '1 minute')
            WHERE device_id=? AND kind='PUSH' AND state='WAITING' AND body->>'monoEvent'='ENTRY'
              AND body->>'orderId'=? RETURNING id
            """,state,attempts,minutes,gate,""+root);
        var body=json.readTree(value("SELECT body::text FROM simulator_delivery WHERE id=?",delivery));
        String ordinaryPin=post(path+"/studio-password",customer,Map.of(),200).required("password").asText();
        post(gatePath,admin,Map.of("event","PIN","code","67#"+ordinaryPin),200);
        db.update("""
            UPDATE simulator_delivery SET body=body||jsonb_build_object('monoAt',LOCALTIMESTAMP(3)-INTERVAL '3 minutes')
            WHERE device_id=? AND body->>'monoEvent'='ENTRY' AND body->>'orderId'=?
            """,gate,""+order);
        post(base+"/"+root+"/clear",admin,Map.of(),200);
        assertEquals("SENT",value("SELECT state FROM simulator_delivery WHERE id=?",delivery));
        gateway.dispatch();
        assertEquals(attempts,id("SELECT attempts FROM simulator_delivery WHERE id=?",delivery));
        assertEquals(1,id("""
            SELECT count(*) FROM device_event WHERE device_id=? AND event_type='ENTRY'
              AND processing_status='UNMATCHED' AND payload_summary->>'orderId'=?
            """,gate,""+order));
        assertEquals(1,id("SELECT count(*) FROM review_task WHERE store_id=? AND business_key LIKE 'DEVICE_EVENT:%'",store));

        // An already copied callback can still arrive after the queue row has been retired.
        gateway.receive(10004,json.valueToTree(List.of(Map.of("body",body))));
        assertEquals(1,id("""
            SELECT count(*) FROM device_event WHERE device_id=? AND event_type='ENTRY' AND processing_status='PROCESSED'
              AND matched_user_id=? AND matched_order_id=?
            """,gate,user,root));
        assertEquals(0,id("SELECT count(*) FROM visit_session WHERE store_id=?",store));
        assertEquals(1,id("SELECT count(*) FROM review_task WHERE store_id=?",store));
        assertEquals("CANCELLED",value("SELECT status FROM booking_order WHERE id=?",root));
        assertEquals("RESERVED",value("SELECT status FROM booking_order WHERE id=?",order));

        // Neither a different customer nor another device in the same store qualifies for the exception.
        db.update("""
            INSERT INTO device_event(merchant_id,store_id,device_id,dedup_key,event_type,occurred_at,received_at,payload_summary)
            SELECT d.merchant_id,d.store_id,d.id,'MISMATCH:'||d.id,'ENTRY',LOCALTIMESTAMP(3)-INTERVAL '3 minutes',
              LOCALTIMESTAMP(3),jsonb_build_object('mock',true,'orderId',?::text,
                'userId',CASE WHEN d.id=? THEN o.user_id::text ELSE ?::text END)
            FROM device d JOIN booking_order o ON o.store_id=d.store_id
            WHERE o.id=? AND d.device_type IN ('LOCK','CAMERA')
            """,root,gate,user,order);
        events.recoverEvents();
        assertEquals(2,id("SELECT count(*) FROM device_event WHERE store_id=? AND dedup_key LIKE 'MISMATCH:%' AND processing_status='UNMATCHED'",store));
        assertEquals(3,id("SELECT count(*) FROM review_task WHERE store_id=? AND business_key LIKE 'DEVICE_EVENT:%'",store));
    }

    @Test void cleanupRetiresQueuedOpenAndIgnoresOnlyClearedTestReceipts() throws Exception {
        String base="/admin/studio/"+store+"/quick-tests";
        long user=addStudioMember("queued");
        String token=tokens.issue(identities.load(Identity.Type.CUSTOMER,user));
        String root=post(base,admin,Map.of("userId",""+user,"gateId",""+gate,"scenario","ENTRY"),200)
                .required("orderId").asText();
        gateway.dispatch();
        long op=post("/app/orders/"+root+"/open-requests",token,Map.of("scanCode",scan,"startVisitOnSuccess",true),202)
                .required("id").asLong();
        post(base+"/"+root+"/clear",admin,Map.of(),200);
        gateway.dispatch();
        assertEquals(0,id("SELECT attempts FROM simulator_delivery WHERE kind='OPEN' AND reference_id=?",op));
        assertEquals(0,id("SELECT count(*) FROM simulator_delivery WHERE device_id=? AND dedup_key=?",gate,"RESULT:"+op));
        long ordinary=post(path+"/open-requests",customer,Map.of("scanCode",scan),202).required("id").asLong();
        gateway.dispatch();
        db.update("UPDATE device_operation SET status='SUPERSEDED' WHERE id=?",ordinary);
        for (long operation:List.of(op,ordinary)) {
            db.update("""
                INSERT INTO device_event(merchant_id,store_id,device_id,dedup_key,event_type,occurred_at,received_at,payload_summary)
                SELECT merchant_id,store_id,device_id,'LATE:'||id,'OPEN_RESULT',LOCALTIMESTAMP(3),LOCALTIMESTAMP(3),
                  jsonb_build_object('mock',true,'operationId',id::text,'result','SUCCEEDED')
                FROM device_operation WHERE id=?
                """,operation);
        }
        events.recoverEvents();
        assertEquals("SUPERSEDED",value("SELECT status FROM device_operation WHERE id=?",op));
        assertEquals(0,id("SELECT count(*) FROM visit_session WHERE store_id=?",store));
        assertEquals("PROCESSED",value("SELECT processing_status FROM device_event WHERE device_id=? AND dedup_key=?",gate,"LATE:"+op));
        assertEquals("UNMATCHED",value("SELECT processing_status FROM device_event WHERE device_id=? AND dedup_key=?",gate,"LATE:"+ordinary));
        assertEquals(1,id("SELECT count(*) FROM review_task WHERE store_id=? AND business_key LIKE 'DEVICE_EVENT:%'",store));
    }

    @Test void cleanupIncludesRenewalOnlyReentryBeforeAndAfterCheckout() throws Exception {
        String base="/admin/studio/"+store+"/quick-tests";
        long user=addStudioMember("again");
        String token=tokens.issue(identities.load(Identity.Type.CUSTOMER,user));
        String current="/app/visits/current?storeId="+store;
        db.update("INSERT INTO wallet_account(user_id,balance_cent) VALUES(?,5000)",user);
        for (boolean leave:List.of(false,true)) {
            var test=post(base,admin,Map.of("userId",""+user,"gateId",""+gate,"scenario","ENDING"),200);
            String root=test.required("orderId").asText();
            String slot=get("/app/orders/"+root,token).at("/ruleSnapshot/studioRenewalSlot").asText();
            var next=post("/app/orders",token,Map.of("slotId",slot,"benefitType","TIME_FEE"),201);
            String renewal=next.required("id").asText();
            assertEquals(test.required("endAt"),get(base,admin).at("/tests/0/authorizedEndAt"));
            post("/app/orders/"+renewal+"/mock-payment",token,Map.of(),200);
            assertEquals(next.required("endAt"),get(base,admin).at("/tests/0/authorizedEndAt"));
            String first=get(current,token).at("/visit/id").asText();
            post("/app/visits/"+first+"/finish",token,Map.of(),200);
            assertEquals("LEFT",get(base,admin).at("/tests/0/visitStatus").asText());
            events.recoverEvents();
            gateway.dispatch();
            assertEquals(renewal,get("/app/access-points/"+scan,token).required("orderId").asText());
            var open=post("/app/orders/"+renewal+"/open-requests",token,Map.of("scanCode",scan,"startVisitOnSuccess",true),202);
            gateway.dispatch();
            long second=id("SELECT entry_visit_guard FROM device_operation WHERE id=?",open.required("id").asLong());
            assertNotEquals(first,""+second);
            assertEquals("IN_STORE",get(base,admin).at("/tests/0/visitStatus").asText());
            assertEquals(next.required("endAt"),get(base,admin).at("/tests/0/authorizedEndAt"));
            events.recoverEvents();
            assertTrue(lit());
            if (leave) {
                post("/app/visits/"+second+"/finish",token,Map.of(),200);
                assertEquals("LEFT",get(base,admin).at("/tests/0/visitStatus").asText());
            }
            post(base+"/"+root+"/clear",admin,Map.of(),200);
            assertFalse(lit());
            assertEquals(2,id("SELECT count(*) FROM visit_session WHERE id IN (?,?) AND status='LEFT'",Long.valueOf(first),second));
            assertEquals(2,id("SELECT count(*) FROM visit_settlement WHERE visit_id IN (?,?) AND calculation_snapshot->>'studioCleared'='true'",Long.valueOf(first),second));
            assertEquals(2,id("SELECT count(*) FROM booking_order WHERE id IN (?,?) AND status='CANCELLED'",Long.valueOf(root),Long.valueOf(renewal)));
            assertEquals(0,id("SELECT sum(CASE WHEN kind='RECEIPT' THEN amount_cent ELSE -amount_cent END) FROM payment_record WHERE user_id=?",user));
            assertEquals(5000,id("SELECT balance_cent FROM wallet_account WHERE user_id=?",user));
            assertEquals("RESERVED",value("SELECT status FROM booking_order WHERE id=?",order));
        }
    }

    @Test void pendingPrivateRenewalCannotBePaidAfterLeaving() throws Exception {
        long user=id("INSERT INTO customer_user(wx_app_id,openid) VALUES('studio-test',?) RETURNING id",scan+"left");
        db.update("INSERT INTO merchant_customer(merchant_id,user_id) SELECT merchant_id,? FROM store WHERE id=?",user,store);
        String token=tokens.issue(identities.load(Identity.Type.CUSTOMER,user));
        String base="/admin/studio/"+store+"/quick-tests";
        String root=post(base,admin,Map.of("userId",""+user,"gateId",""+gate,"scenario","ENDING"),200)
                .required("orderId").textValue();
        String renewal=get("/app/orders/"+root,token).at("/ruleSnapshot/studioRenewalSlot").textValue();
        String next=post("/app/orders",token,Map.of("slotId",renewal,"benefitType","TIME_FEE"),201).required("id").asText();
        String visit=get("/app/visits/current?storeId="+store,token).at("/visit/id").textValue();
        post("/app/visits/"+visit+"/finish",token,Map.of(),200);
        post("/app/orders/"+next+"/mock-payment",token,Map.of("channel","MOCK"),409);
        assertEquals(0,id("SELECT count(*) FROM payment_record WHERE order_id=?",Long.valueOf(next)));
        post(base+"/"+root+"/clear",admin,Map.of(),200);
    }

    @Test void quickTestsExerciseRealQrRenewalOvertimeAndScopedCleanup() throws Exception {
        String base="/admin/studio/"+store+"/quick-tests";
        long user=id("SELECT user_id FROM booking_order WHERE id=?",order);
        long other=id("INSERT INTO customer_user(wx_app_id,openid) VALUES('studio-test',?) RETURNING id",scan+"other");
        String otherToken=tokens.issue(identities.load(Identity.Type.CUSTOMER,other));
        db.update("INSERT INTO wallet_account(user_id,balance_cent) VALUES(?,5000)",user);
        // Keep a normal future booking on the same QR credential throughout creation and cleanup.
        db.update("""
            UPDATE booking_order SET start_at=LOCALTIMESTAMP(3)+INTERVAL '4 hours',
              end_at=LOCALTIMESTAMP(3)+INTERVAL '5 hours' WHERE id=?
            """,order);
        db.update("""
            UPDATE credential_window w SET valid_from=o.start_at-INTERVAL '5 minutes',valid_to=o.end_at
            FROM booking_order o WHERE o.id=? AND w.basis_order_ids=jsonb_build_array(o.id::text)
            """,order);
        String current="/app/visits/current?storeId="+store;
        for (String scenario:List.of("ENTRY","ENDING","OVERTIME")) {
            var input=Map.of("userId",""+user,"gateId",""+gate,"scenario",scenario);
            var test=post(base,admin,input,200);
            String root=test.required("orderId").textValue();
            assertEquals(""+user,test.required("userId").textValue());
            assertEquals(test,get(base,admin).at("/tests/0"));
            var start=java.time.OffsetDateTime.parse(test.required("startAt").asText());
            var end=java.time.OffsetDateTime.parse(test.required("endAt").asText());
            assertEquals(start.plusHours(1),end);
            long expected=switch(scenario) { case "ENTRY" -> 62; case "ENDING" -> 5; default -> -2; };
            assertEquals(60*expected,java.time.Duration.between(java.time.Instant.now(),end.toInstant()).toSeconds(),8);
            post(base,admin,input,409);
            assertEquals("MOCK",value("SELECT channel FROM payment_record WHERE order_id=?",Long.valueOf(root)));
            if (scenario.equals("ENTRY")) {
                gateway.dispatch();
                assertEquals(root,get("/app/access-points/"+scan,customer).required("orderId").textValue());
                var op=post("/app/orders/"+root+"/open-requests",customer,Map.of("scanCode",scan),202);
                gateway.dispatch();
                assertFalse(get(current,customer).hasNonNull("visit"));
                post("/app/visits",customer,Map.of("orderId",root,"operationId",op.required("id").asText()),201);
            }
            assertEquals("IN_STORE",get(base,admin).at("/tests/0/visitStatus").asText());
            var visit=get(current,customer).required("visit");
            assertEquals(root,visit.required("lastOrderId").asText());
            assertEquals("IN_STORE",visit.required("status").asText());
            String path="/app/visits/"+visit.required("id").asText();
            if (scenario.equals("ENDING")) {
                String slots="/app/stores/"+store+"/slots?date="+end.atZoneSameInstant(java.time.ZoneId.of("Asia/Shanghai")).toLocalDate();
                String renewal=value("SELECT rule_snapshot->>'studioRenewalSlot' FROM booking_order WHERE id=?",Long.valueOf(root));
                assertTrue(get(slots,customer).path("items").valueStream().anyMatch(item -> renewal.equals(item.path("id").asText())
                    && root.equals(item.path("studioQuickParent").textValue())
                    && item.path("bookable").asBoolean() && end.equals(java.time.OffsetDateTime.parse(item.path("startAt").asText()))));
                assertFalse(get(slots,otherToken).path("items").valueStream().anyMatch(item -> renewal.equals(item.path("id").asText())));
                var request=Map.of("slotId",renewal,"benefitType","TIME_FEE");
                post("/app/orders",otherToken,request,409);
                post("/app/orders",customer,Map.of("slotId",renewal,"benefitType","COUNT_CARD","memberCardId","1"),409);
                var pending=post("/app/orders",customer,request,201);
                assertEquals(root,pending.at("/ruleSnapshot/studioQuickParent").textValue());
                String next=pending.required("id").asText();
                post("/app/orders/"+next+"/mock-payment",customer,Map.of("channel","WALLET"),409);
                var resumed=get("/app/orders/"+next,customer);
                assertEquals("PENDING_PAYMENT",resumed.path("status").asText());
                assertEquals(root,resumed.at("/ruleSnapshot/studioQuickParent").textValue());
                post("/app/orders/"+next+"/mock-payment",customer,Map.of(),200);
                assertEquals(next,get(current,customer).at("/visit/lastOrderId").asText());
                assertEquals(end.plusHours(1),java.time.OffsetDateTime.parse(get(current,customer).at("/visit/authorizedEndAt").asText()));
            } else if (scenario.equals("OVERTIME")) {
                var estimate=get(path+"/settlement",customer);
                assertTrue(estimate.path("overtimeMinutes").asInt()>=2);
                assertTrue(estimate.path("overtimeAmountCent").asInt()>0);
                assertEquals("PAYMENT_DUE",post(path+"/finish",customer,Map.of(),200).at("/settlement/status").asText());
                post(path+"/mock-overtime-payment",customer,Map.of(),200);
            }
            assertTrue(post(base+"/"+root+"/clear",admin,Map.of(),200).asBoolean());
            assertTrue(get(base,admin).path("tests").isEmpty());
            assertEquals(0,id("SELECT count(*) FROM visit_session WHERE store_id=? AND status='IN_STORE'",store));
            assertEquals(0,id("SELECT count(*) FROM visit_settlement WHERE store_id=? AND status<>'SETTLED'",store));
            assertEquals(1,id("SELECT sum(reserved_count) FROM store_slot WHERE store_id=?",store));
            assertEquals(0,id("SELECT count(*) FROM simulator_pass WHERE order_id=? AND state<>'REVOKED'",Long.valueOf(root)));
            assertEquals(0,id("SELECT count(*) FROM booking_order WHERE store_id=? AND id<>? AND status<>'CANCELLED'",store,order));
            assertEquals(1000,id("SELECT sum(CASE WHEN kind='RECEIPT' THEN amount_cent ELSE -amount_cent END) FROM payment_record WHERE user_id=?",user));
            assertEquals(1,id("SELECT count(*) FROM booking_order WHERE store_id=? AND id=? AND status='RESERVED'",store,order));
            assertEquals(1,id("SELECT count(*) FROM credential_window w JOIN access_credential c ON c.id=w.credential_id AND c.generation=w.generation WHERE w.store_id=? AND w.basis_order_ids=jsonb_build_array(?::text)",store,""+order));
            assertEquals(5000,id("SELECT balance_cent FROM wallet_account WHERE user_id=?",user));
        }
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

    @Test void grantDeliveryAutoRecoversAfterTransientFailure() throws Exception {
        long user=addStudioMember("autogrant");
        String base="/admin/studio/"+store+"/quick-tests";
        long root=post(base,admin,Map.of("userId",""+user,"gateId",""+gate,"scenario","ENTRY"),200)
                .required("orderId").asLong();
        // 首次 dispatch 应成功下发 pass
        gateway.dispatch();
        assertEquals("ACTIVE",value("SELECT state FROM simulator_pass WHERE order_id=?",root));
        // 创建第二个订单用于测试 GRANT 失败后的自动恢复
        long user2=addStudioMember("autogrant2");
        long root2=post(base,admin,Map.of("userId",""+user2,"gateId",""+gate,"scenario","ENTRY"),200)
                .required("orderId").asLong();
        assertEquals(1,db.update("""
            INSERT INTO simulator_delivery(device_id,kind,reference_id,dedup_key,state,attempts,due_at)
            SELECT device_id,'GRANT',id,'GRANT:'||id,'FAILED',3,clock_timestamp()-INTERVAL '2 minutes'
            FROM simulator_pass WHERE device_id=? AND order_id=?
            """,gate,root2));
        assertEquals("QUEUED",value("SELECT state FROM simulator_pass WHERE order_id=?",root2));
        // dispatch → autoRecover 重置为 WAITING → dispatch 循环重新投递
        gateway.dispatch();
        assertEquals("ACTIVE",value("SELECT state FROM simulator_pass WHERE order_id=?",root2));
        assertEquals(1,id("SELECT attempts FROM simulator_delivery WHERE device_id=? AND kind='GRANT' AND reference_id=(SELECT id FROM simulator_pass WHERE order_id=?)",gate,root2));
    }

    @Test void autoRecoverSkipsCancelledOrderAndRevokedPass() throws Exception {
        long user=addStudioMember("nocancel");
        String base="/admin/studio/"+store+"/quick-tests";
        long root=post(base,admin,Map.of("userId",""+user,"gateId",""+gate,"scenario","ENTRY"),200)
                .required("orderId").asLong();
        gateway.dispatch();
        long pass=id("SELECT id FROM simulator_pass WHERE order_id=?",root);
        // 强制 GRANT 投递为 FAILED
        db.update("""
            UPDATE simulator_delivery SET state='FAILED',attempts=3,
              due_at=clock_timestamp()-INTERVAL '2 minutes'
            WHERE device_id=? AND kind='GRANT' AND reference_id=?
            """,gate,pass);
        // 取消订单
        db.update("UPDATE booking_order SET status='CANCELLED',capacity_held=false WHERE id=?",root);
        gateway.dispatch();
        // 订单已取消，pass 被 reconcile 置为 REMOVING，GRANT 投递不应被恢复
        assertEquals("FAILED",value("SELECT state FROM simulator_delivery WHERE device_id=? AND kind='GRANT' AND reference_id=?",gate,pass));
        // 创建另一个订单测试撤销场景
        long user2=addStudioMember("norevoke");
        long root2=post(base,admin,Map.of("userId",""+user2,"gateId",""+gate,"scenario","ENTRY"),200)
                .required("orderId").asLong();
        gateway.dispatch();
        long pass2=id("SELECT id FROM simulator_pass WHERE order_id=?",root2);
        db.update("""
            UPDATE simulator_delivery SET state='FAILED',attempts=3,
              due_at=clock_timestamp()-INTERVAL '2 minutes'
            WHERE device_id=? AND kind='GRANT' AND reference_id=?
            """,gate,pass2);
        // 管理员撤销 pass
        post(gatePath+"/passes/"+pass2+"/revoke",admin,Map.of(),200);
        gateway.dispatch();
        // pass 已撤销，GRANT 投递不应被恢复
        assertEquals("FAILED",value("SELECT state FROM simulator_delivery WHERE device_id=? AND kind='GRANT' AND reference_id=?",gate,pass2));
    }

    @Test void autoRecoverSkipsOpenAndResumesOnlineGrant() throws Exception {
        // OPEN 投递失败后不应被自动恢复
        // 手动创建 OPEN 投递模拟失败场景
        db.update("""
            INSERT INTO simulator_delivery(device_id,kind,reference_id,dedup_key,attempts,state,due_at)
            VALUES(?,'OPEN',0,'OPEN:auto-test',3,'FAILED',clock_timestamp()-INTERVAL '2 minutes')
            ON CONFLICT DO NOTHING
            """,gate);
        long openDelivery=id("""
            SELECT id FROM simulator_delivery WHERE device_id=? AND kind='OPEN' AND dedup_key='OPEN:auto-test'
            """,gate);
        gateway.dispatch();
        assertEquals("FAILED",value("SELECT state FROM simulator_delivery WHERE id=?",openDelivery));

        long user=addStudioMember("pushrecov");
        String base="/admin/studio/"+store+"/quick-tests";
        long root=post(base,admin,Map.of("userId",""+user,"gateId",""+gate,"scenario","ENTRY"),200)
                .required("orderId").asLong();
        db.update("UPDATE device SET online_status='OFFLINE' WHERE id=?",gate);
        gateway.dispatch();
        // pass 应该仍在 QUEUED（GRANT 因设备离线返回 waiting=true）
        assertEquals("QUEUED",value("SELECT state FROM simulator_pass WHERE order_id=?",root));
        db.update("UPDATE device SET online_status='ONLINE' WHERE id=?",gate);
        gateway.dispatch();
        // 现在 GRANT 成功，pass 应为 ACTIVE
        assertEquals("ACTIVE",value("SELECT state FROM simulator_pass WHERE order_id=?",root));
    }
    private long parkBooking() {
        long user=id("SELECT user_id FROM booking_order WHERE id=?",order);
        db.update("""
            UPDATE booking_order SET start_at=LOCALTIMESTAMP(3)+INTERVAL '4 hours',
              end_at=LOCALTIMESTAMP(3)+INTERVAL '5 hours' WHERE id=?
            """,order);
        db.update("""
            UPDATE credential_window w SET valid_from=o.start_at-INTERVAL '5 minutes',valid_to=o.end_at
            FROM booking_order o WHERE o.id=? AND w.basis_order_ids=jsonb_build_array(o.id::text)
            """,order);
        return user;
    }

    private String quick(long user, String scenario) throws Exception {
        return post("/admin/studio/"+store+"/quick-tests",admin,
            Map.of("userId",""+user,"gateId",""+gate,"scenario",scenario),200).required("orderId").asText();
    }

    @Test void thirtyMinuteSlotHonorsSnapshotGraceOccupancyAndNetSpend() throws Exception {
        long user=parkBooking();
        db.update("""
            UPDATE store SET slot_minutes=30,entry_grace_minutes=12,exit_grace_minutes=8,
              no_show_penalty=7,no_show_limit=2,quiet_seconds=3,light_off_delay_seconds=2 WHERE id=?
            """,store);
        String root=quick(user,"ENTRY");
        var booked=get("/app/orders/"+root,customer);
        var rules=booked.required("ruleSnapshot");
        assertEquals(30,rules.required("slotMinutes").asInt());
        assertEquals(12,rules.required("entryGraceMinutes").asInt());
        assertEquals(8,rules.required("exitGraceMinutes").asInt());
        assertEquals(7,rules.required("noShowPenalty").asInt());
        assertEquals(2,rules.required("noShowLimit").asInt());
        assertEquals(1800,id("SELECT extract(epoch from end_at-start_at) FROM booking_order WHERE id=?",Long.valueOf(root)));
        assertEquals(1,id("""
            SELECT COUNT(*) FROM credential_window w JOIN booking_order o ON w.basis_order_ids @> jsonb_build_array(o.id::text)
            WHERE o.id=? AND w.valid_from=o.start_at-INTERVAL '12 minutes' AND w.valid_to=o.end_at+INTERVAL '8 minutes'
            """,Long.valueOf(root)));
        String member="/admin/customers/"+user;
        long collected=get(member,admin).required("totalSpendCent").asLong();
        assertEquals(1000+booked.path("baseAmountCent").asLong(),collected);
        db.update("UPDATE store SET entry_grace_minutes=0,exit_grace_minutes=0 WHERE id=?",store);
        gateway.dispatch();
        String point="/app/stores/"+store;
        assertEquals(0,get(point,customer).at("/store/estimatedOccupancy").asInt(-1));
        post("/app/orders/"+root+"/open-requests",customer,Map.of("scanCode",scan,"startVisitOnSuccess",true),202);
        gateway.dispatch();
        events.recoverEvents();
        var visit=get("/app/visits/current?storeId="+store,customer).required("visit");
        String url="/app/visits/"+visit.required("id").asText();
        assertEquals(8,visit.required("exitGraceMinutes").asInt());
        assertEquals(1,get(point,customer).at("/store/estimatedOccupancy").asInt(-1));
        assertEquals(9,get(point,customer).at("/store/availableCapacity").asInt(-1));
        var finish=post(url+"/finish",customer,Map.of(),200);
        assertEquals(8,finish.at("/settlement/exitGraceMinutes").asInt());
        assertEquals(0,get(point,customer).at("/store/estimatedOccupancy").asInt(-1));
        assertEquals(1000,get(member,admin).required("totalSpendCent").asLong());
        assertEquals("REFUNDED",finish.at("/settlement/baseRefundStatus").asText());
        post(url+"/finish",customer,Map.of(),200);
        assertEquals(1,id("SELECT COUNT(*) FROM payment_record WHERE kind='REFUND' AND order_id=?",Long.valueOf(root)));
    }

    @Test void overtimeCountsOnlyMinutesBeyondFrozenGrace() throws Exception {
        long user=parkBooking();
        db.update("UPDATE store SET slot_minutes=15,exit_grace_minutes=8 WHERE id=?",store);
        String root=quick(user,"OVERTIME");
        assertEquals(900,id("SELECT extract(epoch from end_at-start_at) FROM booking_order WHERE id=?",Long.valueOf(root)));
        db.update("UPDATE store SET exit_grace_minutes=0 WHERE id=?",store);
        String url="/app/visits/"+get("/app/visits/current?storeId="+store,customer).at("/visit/id").asText();
        var estimate=get(url+"/settlement",customer);
        assertEquals(8,estimate.required("exitGraceMinutes").asInt());
        assertTrue(estimate.required("overtimeMinutes").asInt()>=2 && estimate.required("overtimeMinutes").asInt()<=3);
        var finished=post(url+"/finish",customer,Map.of(),200).required("settlement");
        assertEquals(estimate.path("overtimeMinutes"),finished.path("overtimeMinutes"));
        assertEquals(estimate.path("overtimeAmountCent"),finished.path("overtimeAmountCent"));
    }

    @Test void inferredExitStopsClockAndHoldsRefundUntilReviewed() throws Exception {
        long user=parkBooking();
        db.update("UPDATE store SET slot_minutes=30,inactivity_minutes=2 WHERE id=?",store);
        String root=quick(user,"ENDING");
        String visit=get("/app/visits/current?storeId="+store,customer).at("/visit/id").asText();
        db.update("""
            UPDATE store SET message_health='HEALTHY',last_message_observed_at=LOCALTIMESTAMP(3),
             last_human_alarm_at=LOCALTIMESTAMP(3)-INTERVAL '3 minutes',observation_since=LOCALTIMESTAMP(3)-INTERVAL '1 minute'
            WHERE id=?
            """,store);
        attendance.run();
        assertEquals("IN_STORE",value("SELECT status FROM visit_session WHERE id=?",Long.valueOf(visit)));
        db.update("UPDATE store SET observation_since=LOCALTIMESTAMP(3)-INTERVAL '4 minutes' WHERE id=?",store);
        attendance.run();
        attendance.run();
        assertEquals(1,id("""
            SELECT count(*) FROM visit_session v JOIN store s ON s.id=v.store_id
            WHERE v.id=? AND v.status='LEFT' AND v.exit_source='CAMERA_INFERRED' AND v.review_required
              AND v.exit_at=s.last_human_alarm_at
            """,Long.valueOf(visit)));
        assertEquals(0,id("SELECT count(*) FROM payment_record WHERE order_id=? AND kind='REFUND'",Long.valueOf(root)));
        assertEquals("REVIEW_REQUIRED",get("/app/visits/"+visit+"/settlement",customer).path("status").asText());
        long task=id("SELECT id FROM review_task WHERE visit_id=? AND category='SUSPECTED_EXIT'",Long.valueOf(visit));
        String taskPath="/admin/review-tasks/"+task;
        var review=get(taskPath,admin);
        var observing = post("/admin/studio/"+store+"/observe", admin,
                Map.of("gateId",Long.toString(gate),"person",false),200);
        assertTrue(observing.at("/status/lightHeldForReview").asBoolean());
        assertTrue(observing.path("remaining").isNull() || observing.path("remaining").isMissingNode());
        assertTrue(review.hasNonNull("suggestedExitAt"));
        assertEquals(1,review.path("settlementVersion").asLong());
        post(taskPath+"/resolution",admin,Map.of("expectedUpdatedAt",review.path("updatedAt").asText(),
                "resolution","核对中","reason","未确认时间"),409);
        var confirmed=java.time.OffsetDateTime.parse(review.path("suggestedExitAt").asText()).plusMinutes(1);
        var correction=Map.of("visitId",visit,"confirmedExitAt",confirmed.toString(),"reason","录像核对",
                "expectedSettlementVersion",1);
        assertEquals(2,post(taskPath+"/departure-confirmation",admin,correction,200).path("settlementVersion").asLong());
        post(taskPath+"/departure-confirmation",admin,correction,409);
        assertEquals(1,id("SELECT count(*) FROM payment_record WHERE order_id=? AND kind='REFUND'",Long.valueOf(root)));
        assertEquals("SETTLED",get("/app/visits/"+visit+"/settlement",customer).path("status").asText());
        var observed = post("/admin/studio/"+store+"/observe", admin,
                Map.of("gateId",Long.toString(gate),"person",false),200);
        assertFalse(observed.at("/status/lightHeldForReview").asBoolean(true));
        var updated=get(taskPath,admin);
        post(taskPath+"/resolution",admin,Map.of("expectedUpdatedAt",updated.path("updatedAt").asText(),
                "resolution","已核对离场","reason","账单已更新"),200);
        assertEquals("RESOLVED",get(taskPath,admin).path("status").asText());
    }

    @Test void customAbsencePolicyDeductsOnceAndRestrictsAtConfiguredThreshold() {
        db.update("""
            UPDATE booking_order SET start_at=LOCALTIMESTAMP(3)-INTERVAL '66 minutes',
             pay_deadline=LOCALTIMESTAMP(3)-INTERVAL '67 minutes',end_at=LOCALTIMESTAMP(3)-INTERVAL '6 minutes',
             rule_snapshot=rule_snapshot||'{"noShowPenalty":7,"noShowLimit":1}'::jsonb WHERE id=?
            """,order);
        db.update("UPDATE device SET created_at=LOCALTIMESTAMP(3)-INTERVAL '2 hours' WHERE id=?",gate);
        gateway.dispatch();
        attendance.run();
        attendance.run();
        assertEquals(-7,id("SELECT SUM(score_delta) FROM credit_event WHERE order_id=?",order));
        assertEquals(1,id("""
            SELECT COUNT(*) FROM merchant_customer mc JOIN booking_order o USING(merchant_id,user_id)
            WHERE o.id=? AND mc.booking_restricted_until>LOCALTIMESTAMP(3)
            """,order));
    }

    @Test void standardWechatSessionBindsWhenDevelopmentLoginIsDisabled() throws Exception {
        String url="/app/me/phone-binding";
        String phone="138"+String.format("%08d",order%100000000);
        var challenge=post(url+"/challenge",customer,Map.of("phone",phone),200);
        String code=challenge.required("code").asText();
        assertTrue(code.matches("[0-9]{6}"));
        var payload=Map.of("phone",phone,"challengeId",challenge.required("challengeId").asText(),"phoneCode",code);
        var bound=post(url,customer,payload,200);
        assertEquals("138****"+phone.substring(7),bound.path("phoneMasked").asText());
        assertTrue(get("/app/me",customer).required("phoneVerified").asBoolean());
        assertEquals(0,id("SELECT COUNT(*) FROM ephemeral_value WHERE cache_key=?", "binding:"+id("SELECT user_id FROM booking_order WHERE id=?",order)));
    }

    @Test void motionResetsConfiguredLightsAndLightingModeIsRespected() throws Exception {
        String base="/admin/studio/"+store;
        db.update("UPDATE store SET quiet_seconds=3,light_off_delay_seconds=4 WHERE id=?",store);
        post(base+"/light",admin,Map.of("gateId",""+gate,"on",true),200);
        var quiet=Map.of("gateId",""+gate,"person",false);
        assertEquals(7,post(base+"/observe",admin,quiet,200).required("remaining").asInt());
        var seen=post(base+"/observe",admin,Map.of("gateId",""+gate,"person",true),200);
        assertTrue(seen.path("remaining").isNull());
        assertTrue(seen.at("/status/lit").asBoolean());
        assertEquals(7,post(base+"/observe",admin,quiet,200).required("remaining").asInt());
        db.update("UPDATE store SET light_mode='MANUAL' WHERE id=?",store);
        var manual=post(base+"/observe",admin,quiet,200);
        assertTrue(manual.path("remaining").isNull());
        assertTrue(manual.at("/status/lit").asBoolean());
    }
}
