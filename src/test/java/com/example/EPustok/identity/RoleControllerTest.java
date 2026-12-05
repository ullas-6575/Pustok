package com.example.EPustok.identity;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.server.ResponseStatusException;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Rejected admin actions come back to the account page with a flashed error instead of an error page. */
class RoleControllerTest {
    private final AdminService admin = mock(AdminService.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new RoleController(admin)).build();

    @Test void refusedRoleChangeIsFlashed() throws Exception {
        doThrow(new ResponseStatusException(HttpStatus.BAD_REQUEST, "Use merchant application approval"))
                .when(admin).changeRoles(7L, java.util.Set.of(Role.BUYER, Role.MERCHANT));
        mvc.perform(post("/admin/users/7/roles").param("roles", "BUYER", "MERCHANT"))
                .andExpect(status().isFound()).andExpect(redirectedUrl("/admin"))
                .andExpect(flash().attribute("error", "Use merchant application approval"))
                .andExpect(flash().attributeCount(1));
    }

    @Test void refusedEnableChangeIsFlashed() throws Exception {
        doThrow(new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found")).when(admin).setEnabled(99L, false);
        mvc.perform(post("/admin/users/99/enabled").param("enabled", "false"))
                .andExpect(redirectedUrl("/admin")).andExpect(flash().attribute("error", "User not found"));
    }

    @Test void successStillFlashesTheMessage() throws Exception {
        mvc.perform(post("/admin/users/7/enabled").param("enabled", "true"))
                .andExpect(redirectedUrl("/admin")).andExpect(flash().attribute("message", "Account enabled."));
    }

    @Test void malformedRequestsAreFlashed() throws Exception {
        for (var request : java.util.List.of(
                post("/admin/users/7/roles").param("roles", "ROOT"),
                post("/admin/users/7/roles").param("roles", "BUYER", "ROOT"),
                post("/admin/users/7/roles"),
                post("/admin/users/abc/signout"),
                post("/admin/users/abc/enabled").param("enabled", "true"),
                get("/admin").param("page", "x"))) {
            mvc.perform(request).andExpect(status().isFound()).andExpect(redirectedUrl("/admin"))
                    .andExpect(flash().attribute("error", RoleController.INVALID_REQUEST));
        }
        verifyNoInteractions(admin);
    }

    @Test void removingTheSellerRoleAndForcingSignOutAreFlashed() throws Exception {
        mvc.perform(post("/admin/users/7/roles").param("roles", "BUYER"))
                .andExpect(redirectedUrl("/admin")).andExpect(flash().attribute("message", "Account roles updated."));
        verify(admin).changeRoles(7L, java.util.Set.of(Role.BUYER));
        mvc.perform(post("/admin/users/7/signout"))
                .andExpect(redirectedUrl("/admin"))
                .andExpect(flash().attribute("message", "Account signed out on all devices."));
        verify(admin).signOutEverywhere(7L);
    }

    @Test void refusedForcedSignOutIsFlashed() throws Exception {
        doThrow(new ResponseStatusException(HttpStatus.CONFLICT, "Admin accounts cannot be changed here"))
                .when(admin).signOutEverywhere(1L);
        mvc.perform(post("/admin/users/1/signout"))
                .andExpect(redirectedUrl("/admin"))
                .andExpect(flash().attribute("error", "Admin accounts cannot be changed here"));
    }

    @Test void negativePageIsFlashed() throws Exception {
        mvc.perform(get("/admin").param("page", "-1"))
                .andExpect(redirectedUrl("/admin")).andExpect(flash().attribute("error", "Invalid page"));
        verifyNoInteractions(admin);
    }
}
