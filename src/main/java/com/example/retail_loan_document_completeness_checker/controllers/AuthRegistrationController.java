package com.example.retail_loan_document_completeness_checker.controllers;

import com.example.retail_loan_document_completeness_checker.security.DatabaseUserDetailsService;
import com.example.retail_loan_document_completeness_checker.security.LenderContextResolver;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.provisioning.UserDetailsManager;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthRegistrationController {

    private final UserDetailsService userDetailsService;
    private final PasswordEncoder passwordEncoder = PasswordEncoderFactories.createDelegatingPasswordEncoder();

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
    public ResponseEntity<?> register(@RequestBody RegisterCustomerRequest request) {
        if (request == null) {
            return problemResponse(HttpStatus.BAD_REQUEST, "Invalid registration request",
                    "INVALID_REQUEST", "Thiếu thông tin đăng ký.");
        }

        String identifier = request.identifier() == null ? "" : request.identifier().trim();
        String fullName = request.fullName() == null ? "" : request.fullName().trim();
        String password = request.password() == null ? "" : request.password();
        String phone = request.phone() == null || request.phone().isBlank() ? null : request.phone().trim();

        if (!identifier.matches("^\\d{9,12}$")) {
            return problemResponse(HttpStatus.BAD_REQUEST, "Invalid identifier",
                    "INVALID_IDENTIFIER", "Số CCCD/CMND phải gồm 9 đến 12 chữ số.");
        }

        if (fullName.isEmpty() || fullName.length() > 200) {
            return problemResponse(HttpStatus.BAD_REQUEST, "Invalid full name",
                    "INVALID_FULL_NAME", "Vui lòng nhập họ và tên đầy đủ (tối đa 200 ký tự).");
        }

        if (phone != null && (!phone.matches("^[0-9+\\s-]{8,20}$") || phone.replaceAll("\\D", "").length() < 8)) {
            return problemResponse(HttpStatus.BAD_REQUEST, "Invalid phone",
                    "INVALID_PHONE", "Số điện thoại không hợp lệ.");
        }

        if (password.length() < 6) {
            return problemResponse(HttpStatus.BAD_REQUEST, "Weak password",
                    "WEAK_PASSWORD", "Mật khẩu phải có ít nhất 6 ký tự.");
        }

        if (userDetailsService instanceof DatabaseUserDetailsService dbUsers) {
            synchronized (dbUsers) {
                if (dbUsers.userExists(identifier)) {
                    return problemResponse(HttpStatus.CONFLICT, "Account already exists",
                            "ACCOUNT_ALREADY_EXISTS", "Số CCCD này đã được đăng ký tài khoản. Vui lòng đăng nhập.");
                }
                dbUsers.registerCustomer(identifier, password, fullName, phone);
            }
        } else if (userDetailsService instanceof UserDetailsManager manager) {
            synchronized (manager) {
                if (manager.userExists(identifier)) {
                    return problemResponse(HttpStatus.CONFLICT, "Account already exists",
                            "ACCOUNT_ALREADY_EXISTS", "Số CCCD này đã được đăng ký tài khoản. Vui lòng đăng nhập.");
                }
                manager.createUser(User.withUsername(identifier)
                        .password(passwordEncoder.encode(password))
                        .authorities(List.of(
                                new SimpleGrantedAuthority("ROLE_CUSTOMER"),
                                new SimpleGrantedAuthority(LenderContextResolver.DEFAULT_LENDER_ID)
                        ))
                        .build());
            }
        } else {
            return problemResponse(HttpStatus.SERVICE_UNAVAILABLE, "Registration unavailable",
                    "REGISTRATION_UNAVAILABLE", "Chức năng đăng ký hiện không khả dụng trên môi trường này.");
        }

        return ResponseEntity.status(HttpStatus.CREATED).body(Map.of(
                "identifier", identifier,
                "fullName", fullName,
                "role", "CUSTOMER",
                "lenderId", LenderContextResolver.DEFAULT_LENDER_ID,
                "message", "Đăng ký tài khoản khách hàng thành công."
        ));
    }

    private ResponseEntity<ProblemDetail> problemResponse(HttpStatus status, String title, String code, String detail) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setTitle(title);
        problem.setProperty("code", code);
        return ResponseEntity.status(status).body(problem);
    }
}