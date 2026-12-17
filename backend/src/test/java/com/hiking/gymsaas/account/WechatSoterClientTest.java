package com.hiking.gymsaas.account;

import com.hiking.gymsaas.account.service.WechatSoterClient;
import com.hiking.gymsaas.common.exception.BusinessException;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

class WechatSoterClientTest {
    @Test void verifyOriginalPayloadReuseTokenAndFailClosed() {
        var builder=RestClient.builder();
        var server=MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo("https://api.weixin.qq.com/cgi-bin/stable_token"))
                .andRespond(withSuccess("""
                    {"access_token":"test-token","expires_in":7200}
                    """, MediaType.APPLICATION_JSON));
        for (String result:new String[]{"true","false","null"}) {
            server.expect(requestTo("https://api.weixin.qq.com/cgi-bin/soter/verify_signature?access_token=test-token"))
                    .andExpect(jsonPath("$.openid").value("server-user"))
                    .andExpect(jsonPath("$.json_string").value("{  }"))
                    .andExpect(jsonPath("$.json_signature").value("example"))
                    .andRespond(withSuccess("{\"errcode\":0,\"is_ok\":"+result+"}",MediaType.APPLICATION_JSON));
        }
        var client=new WechatSoterClient(builder,"test-id","test-secret");
        assertTrue(client.verify("server-user","{  }","example"));
        assertFalse(client.verify("server-user","{  }","example"));
        assertThrows(BusinessException.class,()->client.verify("server-user","{  }","example"));
        server.verify();
    }
}
