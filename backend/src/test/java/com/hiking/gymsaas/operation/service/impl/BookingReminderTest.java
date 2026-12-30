package com.hiking.gymsaas.operation.service.impl;

import com.hiking.gymsaas.common.exception.BusinessException;
import java.time.LocalDateTime;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.http.*;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClient;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

class BookingReminderTest {
    private final RestClient.Builder http=RestClient.builder();
    private final MockRestServiceServer wx=MockRestServiceServer.bindTo(http).build();
    private final MockEnvironment env=new MockEnvironment()
        .withProperty("app.wechat.app-id","reminder-test").withProperty("app.wechat.app-secret","fixture")
        .withProperty("app.wechat.reminders.entry-id","arrival").withProperty("app.wechat.reminders.end-id","renew")
        .withProperty("app.wechat.reminders.entry-fields","thing1=store,time2=time")
        .withProperty("app.wechat.reminders.end-fields","time3=time,thing4=note");
    private static final String BASE="https://api.weixin.qq.com/cgi-bin/";
    private static void fixedLength(org.springframework.http.client.ClientHttpRequest request) {
        var headers=request.getHeaders();
        assertEquals(MediaType.APPLICATION_JSON,headers.getContentType());
        assertTrue(headers.getContentLength()>0,"微信网关要求明确的请求长度");
    }
    private void token() {
        wx.expect(requestTo(BASE+"stable_token")).andExpect(method(HttpMethod.POST))
          .andExpect(BookingReminderTest::fixedLength)
          .andRespond(withSuccess("{\"access_token\":\"stub\",\"expires_in\":7200}",MediaType.APPLICATION_JSON));
    }

    @Test void disabledByDefault() {
        var client=new WechatReminderClient(http,env);
        assertFalse(client.enabled());
        var service=new BookingReminderService(null,null,client);
        assertTrue(service.setup(1).templates().isEmpty());
        assertTrue(service.options(1,1,List.of()).templates().isEmpty());
        service.scan();
        wx.verify();
    }

    @Test void distinguishesRevocationFromUnknownDelivery() {
        var client=new WechatReminderClient(http,env.withProperty("app.wechat.reminders.enabled","true"));
        token();
        wx.expect(requestTo(BASE+"message/subscribe/send?access_token=stub"))
          .andExpect(BookingReminderTest::fixedLength)
          .andExpect(content().json("""
            {"touser":"test","template_id":"arrival","miniprogram_state":"trial",
             "page":"pages/index?reminderOrder=123","data":{"thing1":{"value":"门店"},"time2":{"value":"2027-01-01 01:00"}}}
            """)).andRespond(withSuccess("{\"errcode\":43101}",MediaType.APPLICATION_JSON));
        wx.expect(requestTo(BASE+"message/subscribe/send?access_token=stub")).andRespond(withServerError());
        LocalDateTime time=LocalDateTime.parse("2026-12-31T17:00");
        assertEquals(WechatReminderClient.Result.FAILED,client.send("ENTRY","test","门店",time,123).result());
        assertEquals(WechatReminderClient.Result.UNKNOWN,client.send("END","test","门店",time,123).result());
        wx.verify();
    }

    @Test
    @EnabledIfEnvironmentVariable(named="FOUNDATION_DB_URL",matches="jdbc:postgresql://127[.]0[.]0[.]1:[0-9]+/hiking_foundation_test([?].*)?")
    void onlyAuthorizedCurrentRemindersAreDeliveredOnce() {
        var ds=new DriverManagerDataSource(System.getenv("FOUNDATION_DB_URL"),"foundation_app",System.getenv("FOUNDATION_DB_PASSWORD"));
        var db=new JdbcTemplate(ds);
        var service=new BookingReminderService(db,null,new WechatReminderClient(http,env.withProperty("app.wechat.reminders.enabled","true")));
        new TransactionTemplate(new DataSourceTransactionManager(ds)).executeWithoutResult(tx->{
            tx.setRollbackOnly();
            db.execute("SET LOCAL TIME ZONE 'UTC'");
            // 独立执行时 Spring 应用可能尚未启动。在本事务内升级测试库，结束时连同样例一起回滚。
            if (db.queryForObject("SELECT to_regclass('booking_order') IS NULL",Boolean.class)) {
                new ResourceDatabasePopulator(new ClassPathResource("schema.sql")).execute(ds);
            } else if (db.queryForObject("SELECT to_regclass('booking_reminder') IS NULL",Boolean.class)) {
                new ResourceDatabasePopulator(new ClassPathResource("mono-v4.pgsql")).execute(ds);
            }
            long m=db.queryForObject("INSERT INTO merchant(name) VALUES('test') RETURNING id",Long.class);
            long u=db.queryForObject("INSERT INTO customer_user(wx_app_id,openid) VALUES('reminder-test','user') RETURNING id",Long.class);
            assertEquals(new BookingReminderService.Setup(Long.toString(u),Map.of("ENTRY","arrival","END","renew")),service.setup(u));
            assertTrue(service.setup(-1).templates().isEmpty());
            db.update("INSERT INTO merchant_customer(merchant_id,user_id) VALUES(?,?)",m,u);
            long s=db.queryForObject("""
                INSERT INTO store(merchant_id,name,address,images,open_time,close_time,capacity,is_24h)
                VALUES(?,'门店','test','[]','00:00','00:00',10,true) RETURNING id
                """,Long.class,m);
            long slot=db.queryForObject("""
                INSERT INTO store_slot(merchant_id,store_id,start_at,end_at,capacity,price_cent)
                VALUES(?,?,LOCALTIMESTAMP+interval '40 minutes',LOCALTIMESTAMP+interval '100 minutes',10,1000) RETURNING id
                """,Long.class,m,s);
            long o=db.queryForObject("""
                INSERT INTO booking_order(merchant_id,store_id,user_id,slot_id,order_no,benefit_type,start_at,end_at,
                  pay_deadline,base_amount_cent,overtime_price_cent,overtime_cap_cent,rule_snapshot,status,confirmed_at)
                SELECT merchant_id,store_id,?,id,'test-reminders','TIME_FEE',start_at,end_at,start_at,1000,100,3000,
                  '{}','RESERVED',LOCALTIMESTAMP FROM store_slot WHERE id=? RETURNING id
                """,Long.class,u,slot);
            assertThrows(BusinessException.class,()->service.options(u+1,o,List.of("arrival")));
            assertTrue(service.options(u,o,List.of("unknown")).subscribed().isEmpty());
            assertEquals(1,service.options(u,o,List.of("arrival")).subscribed().size());
            assertEquals(2,service.options(u,o,List.of("arrival","renew")).subscribed().size());
            token();
            wx.expect(requestTo(BASE+"message/subscribe/send?access_token=stub"))
              .andExpect(jsonPath("$.template_id").value("arrival")).andExpect(jsonPath("$.touser").value("user"))
              .andRespond(withSuccess("{\"errcode\":0}",MediaType.APPLICATION_JSON));
            service.dispatch();
            db.update("UPDATE booking_order SET start_at=LOCALTIMESTAMP+interval '30 minutes',pay_deadline=LOCALTIMESTAMP,status='CANCELLED',capacity_held=false WHERE id=?",o);
            service.dispatch();
            assertEquals(2,db.queryForObject("SELECT count(*) FROM booking_reminder WHERE order_id=? AND state='PENDING'",Integer.class,o));
            db.update("UPDATE booking_order SET status='RESERVED',capacity_held=true WHERE id=?",o);
            service.dispatch();
            service.dispatch();
            wx.verify();
            wx.reset();
            db.update("UPDATE booking_order SET start_at=LOCALTIMESTAMP-interval '50 minutes',end_at=LOCALTIMESTAMP+interval '10 minutes',pay_deadline=LOCALTIMESTAMP-interval '1 hour',status='IN_USE' WHERE id=?",o);
            service.dispatch();
            long v=db.queryForObject("""
                INSERT INTO visit_session(merchant_id,store_id,user_id,visit_no,entry_at,entry_source,authorized_end_at,last_order_id)
                VALUES(?,?,?,'reminder-visit',LOCALTIMESTAMP-interval '45 minutes','DEVICE',LOCALTIMESTAMP+interval '40 minutes',?) RETURNING id
                """,Long.class,m,s,u,o);
            service.dispatch();
            db.update("UPDATE visit_session SET authorized_end_at=LOCALTIMESTAMP+interval '10 minutes',status='LEFT',exit_at=LOCALTIMESTAMP,exit_source='DEVICE' WHERE id=?",v);
            service.dispatch();
            assertEquals("PENDING",db.queryForObject("SELECT state FROM booking_reminder WHERE order_id=? AND kind='END'",String.class,o));
            db.update("UPDATE visit_session SET status='IN_STORE',exit_at=null,exit_source=null WHERE id=?",v);
            wx.expect(requestTo(BASE+"message/subscribe/send?access_token=stub"))
              .andExpect(jsonPath("$.template_id").value("renew"))
              .andExpect(jsonPath("$.page").value("pages/index?reminderVisit="+v))
              .andRespond(withSuccess("{\"errcode\":0}",MediaType.APPLICATION_JSON));
            service.dispatch();
            service.dispatch();
            wx.verify();
            assertEquals(2,db.queryForObject("SELECT count(*) FROM booking_reminder WHERE order_id=? AND state='SENT'",Integer.class,o));
        });
    }
}
