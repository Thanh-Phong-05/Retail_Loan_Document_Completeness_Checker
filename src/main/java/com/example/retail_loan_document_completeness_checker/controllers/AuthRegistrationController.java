package com.example.retail_loan_document_completeness_checker.controllers;

import com.example.retail_loan_document_completeness_checker.security.DatabaseUserDetailsService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.provisioning.UserDetailsManager;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.Set;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthRegistrationController {

    private static final Set<String> RESERVED_USERNAMES = Set.of("officer", "reviewer", "admin");

    private final UserDetailsService userDetailsService;

    public AuthRegistrationController(UserDetailsService userDetailsService) {
        this.userDetailsService = userDetailsService;
    }

    public record RegisterCustomerRequest(
            String identifier,
            String fullName,
            String phone,
            String password
    ) {}

    @PostMapping("/register")
    public ResponseEntity<Map<String, Object>> register(@RequestBody RegisterCustomerRequest request) {
        if (request == null) {
            return ResponseEntity.badRequest().body(Map.of(
                    "code", "INVALID_REQUEST",
                    "detail", "Thiếu thông tin đăng ký."
            ));
        }

        String identifier = request.identifier() == null ? "" : request.identifier().trim();
        String fullName = request.fullName() == null ? "" : request.fullName().trim();
        String password = request.password() == null ? "" : request.password();

        if (!identifier.matches("^\\d{9,12}$")) {
            return ResponseEntity.badRequest().body(Map.of(
                    "code", "INVALID_IDENTIFIER",
                    "detail", "Số CCCD/CMND phải gồm 9 đến 12 chữ số."
            ));
        }

        if (RESERVED_USERNAMES.contains(identifier.toLowerCase())) {
            return ResponseEntity.badRequest().body(Map.of(
                    "code", "RESERVED_IDENTIFIER",
                    "detail", "Tài khoản này không được phép đăng ký."
            ));
        }

        if (fullName.isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of(
                    "code", "INVALID_FULL_NAME",
                    "detail", "Vui lòng nhập họ và tên đầy đủ."
            ));
        }

        if (password.length() < 6) {
            return ResponseEntity.badRequest().body(Map.of(
                    "code", "WEAK_PASSWORD",
                    "detail", "Mật khẩu phải có ít nhất 6 ký tự."
            ));
        }

        String phone = request.phone() == null ? null : request.phone().trim();

        if (userDetailsService instanceof DatabaseUserDetailsService dbUsers) {
            synchronized (dbUsers) {
                if (dbUsers.userExists(identifier)) {
                    return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of(
                            "code", "ACCOUNT_ALREADY_EXISTS",
                            "detail", "Số CCCD này đã được đăng ký tài khoản. Vui lòng đăng nhập."
                    ));
                }
                dbUsers.registerCustomer(identifier, password, fullName, phone);
            }
        } else if (userDetailsService instanceof UserDetailsManager manager) {
            synchronized (manager) {
                if (manager.userExists(identifier)) {
                    return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of(
                            "code", "ACCOUNT_ALREADY_EXISTS",
                            "detail", "Số CCCD này đã được đăng ký tài khoản. Vui lòng đăng nhập."
                    ));
                }

                manager.createUser(User.withUsername(identifier)
                        .password("{noop}" + password)
                        .roles("CUSTOMER")
                        .build());
            }
        } else {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(Map.of(
                    "code", "REGISTRATION_UNAVAILABLE",
                    "detail", "Chức năng đăng ký hiện không khả dụng trên môi trường này."
            ));
        }

        return ResponseEntity.status(HttpStatus.CREATED).body(Map.of(
                "identifier", identifier,
                "fullName", fullName,
                "role", "CUSTOMER",
                "message", "Đăng ký tài khoản khách hàng thành công."
        ));
    }
}
