package com.example.retail_loan_document_completeness_checker.security;

import com.example.retail_loan_document_completeness_checker.models.AppUser;
import com.example.retail_loan_document_completeness_checker.repositories.AppUserRepository;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.Instant;
import java.util.List;
import java.util.Locale;

public class DatabaseUserDetailsService implements UserDetailsService {

    private final AppUserRepository repository;
    private final PasswordEncoder passwordEncoder = PasswordEncoderFactories.createDelegatingPasswordEncoder();

    public DatabaseUserDetailsService(AppUserRepository repository) {
        this.repository = repository;
        seedDefaultUsers();
    }

    private void seedDefaultUsers() {
        seedIfMissing("reviewer", "reviewer123", "Alex Morgan", "REVIEWER", LenderContextResolver.DEFAULT_LENDER_ID);
        seedIfMissing("officer", "officer123", "Nguyễn Minh Officer", "OFFICER", LenderContextResolver.DEFAULT_LENDER_ID);
        seedIfMissing("checker", "checker123", "Trần Quốc Checker", "CHECKER", LenderContextResolver.DEFAULT_LENDER_ID);
        seedIfMissing("customer", "customer123", "Khách hàng mẫu", "CUSTOMER", LenderContextResolver.DEFAULT_LENDER_ID);
        seedIfMissing("079099001234", "customer123", "Nguyễn Văn A", "CUSTOMER", LenderContextResolver.DEFAULT_LENDER_ID);
        seedIfMissing("reviewer_vcb", "reviewer123", "Reviewer VCB", "REVIEWER", "LENDER_VCB");
        seedIfMissing("checker_vcb", "checker123", "Checker VCB", "CHECKER", "LENDER_VCB");
        seedIfMissing("officer_bidv", "officer123", "Officer BIDV", "OFFICER", "LENDER_BIDV");
        seedIfMissing("checker_bidv", "checker123", "Checker BIDV", "CHECKER", "LENDER_BIDV");
    }

    private void seedIfMissing(String username, String rawPassword, String fullName, String role, String lenderId) {
        try {
            if (!repository.existsById(username)) {
                AppUser user = new AppUser();
                user.setUsername(username);
                user.setPasswordHash(passwordEncoder.encode(rawPassword));
                user.setFullName(fullName);
                user.setRole(role);
                user.setLenderId(LenderContextResolver.normalizeLenderId(lenderId));
                user.setCreatedAt(Instant.now());
                repository.save(user);
            }
        } catch (RuntimeException ignored) {
            // Bảng có thể chưa tạo xong trong lần khởi động đầu tiên
        }
    }

    public boolean userExists(String username) {
        return repository.existsById(username);
    }

    public void registerCustomer(String username, String rawPassword, String fullName, String phone) {
        AppUser user = new AppUser();
        user.setUsername(username);
        user.setPasswordHash(passwordEncoder.encode(rawPassword));
        user.setFullName(fullName);
        user.setPhone(phone);
        user.setRole("CUSTOMER");
        user.setLenderId(LenderContextResolver.DEFAULT_LENDER_ID);
        user.setCreatedAt(Instant.now());
        repository.save(user);
    }

    @Override
    public UserDetails loadUserByUsername(String username) throws UsernameNotFoundException {
        AppUser user = repository.findById(username)
                .orElseThrow(() -> new UsernameNotFoundException("User not found: " + username));
        String rawRole = user.getRole() == null ? "CUSTOMER" : user.getRole().trim().toUpperCase(Locale.ROOT);
        String roleAuthority = rawRole.startsWith("ROLE_") ? rawRole : "ROLE_" + rawRole;
        String lenderAuthority = LenderContextResolver.toAuthority(user.getLenderId());
        return User.withUsername(user.getUsername())
                .password(user.getPasswordHash())
                .authorities(List.of(
                        new SimpleGrantedAuthority(roleAuthority),
                        new SimpleGrantedAuthority(lenderAuthority)
                ))
                .build();
    }
}