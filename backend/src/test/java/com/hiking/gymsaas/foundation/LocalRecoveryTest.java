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
class LocalRecoveryTest {
    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) {
        FoundationTestProperties.configure(registry);
        registry.add("app.security.dev.enabled", () -> "false");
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

    long failed() throws Exception {
        long u=id("INSERT INTO customer_user(wx_app_id,openid) VALUES('studio-test',?) RETURNING id",scan+"local");
        db.update("INSERT INTO merchant_customer(merchant_id,user_id) SELECT merchant_id,? FROM store WHERE id=?",u,store);
        long root=post("/admin/studio/"+store+"/quick-tests",admin,Map.of("userId",""+u,"gateId",""+gate,"scenario","ENTRY"),200).required("orderId").asLong();
        long p=id("SELECT id FROM simulator_pass WHERE order_id=?",root);
        assertEquals("QUEUED",state(p));
        db.update("INSERT INTO simulator_delivery(device_id,kind,reference_id,dedup_key,state,attempts,due_at) VALUES(?,'GRANT',?,?,'FAILED',3,clock_timestamp()-interval '2 minutes')",gate,p,"GRANT:"+p);
        return p;
    }
    String state(long p){return value("select state from simulator_pass where id=?",p);}
    @Test void coolDownAndConcurrentRecovery() throws Exception {
        long p=failed();
        db.update("UPDATE simulator_delivery SET due_at=clock_timestamp() WHERE device_id=? AND dedup_key=?",gate,"GRANT:"+p);
        gateway.dispatch(); assertEquals("QUEUED",state(p));
        db.update("UPDATE simulator_delivery SET due_at=clock_timestamp()-interval '2 minutes' WHERE device_id=? AND dedup_key=?",gate,"GRANT:"+p);
        var barrier=new java.util.concurrent.CyclicBarrier(2);
        try(var pool=java.util.concurrent.Executors.newFixedThreadPool(2)){
            var runs=new ArrayList<java.util.concurrent.Future<?>>();
            for(int i=0;i<2;i++)runs.add(pool.submit(()->{barrier.await();gateway.dispatch();return true;}));
            for(var r:runs)r.get(30,java.util.concurrent.TimeUnit.SECONDS);
        }
        assertEquals("ACTIVE",state(p));
        assertEquals(1,id("select count(*) from device_event where device_id=? and dedup_key=?",gate,"EPS:SYNC:"+p));
        assertEquals(1,id("select attempts from simulator_delivery where device_id=? and dedup_key=?",gate,"GRANT:"+p));
    }
    @Test void failedReceiptWithoutOpening() throws Exception {
        long p=failed();
        db.update("update simulator_delivery set state='SENT' where device_id=? and dedup_key=?",gate,"GRANT:"+p);
        db.update("update simulator_pass set state='ISSUED' where id=?",p);
        db.update("""
          insert into simulator_delivery(device_id,kind,dedup_key,msg_type,body,state,attempts,due_at)
          select id,'PUSH',?,10007,jsonb_build_object('deviceSerial',provider_device_id,'monoDevice',id,'monoEvent','PASS_ISSUED','monoKey',?::text,'monoAt',LOCALTIMESTAMP(3),'monoPass',?::bigint,'result','SUCCEEDED'),'FAILED',3,clock_timestamp()-interval '2 minutes' from device where id=?
          ""","SYNC:"+p,"SYNC:"+p,p,gate);
        db.update("insert into simulator_delivery(device_id,kind,reference_id,dedup_key,state,attempts,due_at) values(?,'OPEN',0,'OPEN:test','FAILED',3,clock_timestamp()-interval '2 minutes')",gate);
        gateway.dispatch();
        assertEquals("FAILED",value("select state from simulator_delivery where device_id=? and dedup_key='OPEN:test'",gate));
        assertEquals("ACTIVE",state(p));
        assertEquals(0,id("select count(*) from visit_session where store_id=?",store));
    }
    @Test void expiredFailsClosed() throws Exception {
        long p=failed();
        db.update("UPDATE booking_order SET start_at=LOCALTIMESTAMP(3)-INTERVAL '1 hour',pay_deadline=LOCALTIMESTAMP(3)-INTERVAL '1 hour',end_at=LOCALTIMESTAMP(3) WHERE id=(select order_id from simulator_pass where id=?)",p);
        gateway.dispatch();
        assertNotEquals("ACTIVE",state(p));
        assertEquals("FAILED",value("select state from simulator_delivery where device_id=? and dedup_key=?",gate,"GRANT:"+p));
    }
    @Test void eightRevokedJobsDoNotBlockNinth() throws Exception {
        for (int i=0;i<8;i++) {
            long old=id("insert into simulator_pass(device_id,order_id,state,replaces_id) values (?,?,'REVOKED',?) returning id",
                    gate,order,id("select max(id) from simulator_pass where order_id=?",order));
            db.update("""
                insert into simulator_delivery(device_id,kind,reference_id,dedup_key,state,attempts,due_at)
                values(?,'GRANT',?,?,'FAILED',3,clock_timestamp()-interval '3 minutes')
                """,gate,old,"GRANT:"+old);
        }
        long p=failed();
        gateway.dispatch();
        assertEquals("ACTIVE",state(p));
        assertEquals(8,id("select count(*) from simulator_delivery where device_id=? and kind='GRANT' and state='FAILED'",gate));
    }
}
