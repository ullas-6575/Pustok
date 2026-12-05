package com.example.EPustok.identity;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.Set;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin/users")
public class AdminApiController {
    private final AdminService admin;
    public AdminApiController(AdminService admin) { this.admin=admin; }
    @GetMapping public List<AdminService.AccountView> users(@RequestParam(defaultValue="0") int page, @RequestParam(defaultValue="50") int size) {
        return admin.accounts(page, size);
    }
    /** Replaces the account's roles, for example {"roles":["BUYER"]} to withdraw MERCHANT. */
    @PutMapping("/{id}/roles")
    public AdminService.AccountView roles(@PathVariable long id,@Valid @RequestBody RolesRequest request) { return admin.changeRoles(id,request.roles()); }
    @PostMapping("/{id}/signout")
    public AdminService.AccountView signOut(@PathVariable long id) { return admin.signOutEverywhere(id); }
    @PatchMapping("/{id}/enabled")
    public AdminService.AccountView enabled(@PathVariable long id,@Valid @RequestBody EnabledRequest request) { return admin.setEnabled(id,request.enabled()); }
    public record RolesRequest(@NotEmpty Set<@NotNull Role> roles) {}
    public record EnabledRequest(@NotNull Boolean enabled) {}
}
