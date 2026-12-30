package com.hiking.gymsaas.foundation;

import com.hiking.gymsaas.common.exception.BusinessException;
import com.hiking.gymsaas.common.security.Identity;
import com.hiking.gymsaas.device.controller.CampusCameraController;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import static org.junit.jupiter.api.Assertions.*;

class CampusCameraTest {
    private final CampusCameraController camera = new CampusCameraController(5, "ab".repeat(32));

    private void login(long merchant, String role, List<Long> stores) {
        var user = new Identity(Identity.Type.ADMIN, 8, merchant, 0, role, List.of(), stores);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, user.authorities()));
    }

    @AfterEach void clear() { SecurityContextHolder.clearContext(); }

    @Test void onlyPairedMerchantAdminReceivesFreshTickets() throws Exception {
        login(5, "ADMIN", null);
        assertFalse(new CampusCameraController(5, "").enabled().data());
        assertTrue(camera.enabled().data());
        assertNotEquals(camera.ticket().data(), camera.ticket().data());
        login(6, "ADMIN", null);
        assertThrows(BusinessException.class, camera::ticket);
        login(5, "OPERATOR", null);
        assertThrows(BusinessException.class, camera::ticket);
        login(5, "ADMIN", List.of(1L));
        assertThrows(BusinessException.class, camera::ticket);
    }
}
