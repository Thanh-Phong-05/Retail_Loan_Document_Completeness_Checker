package com.example.retail_loan_document_completeness_checker.security;

import com.example.retail_loan_document_completeness_checker.models.AppUser;
import com.example.retail_loan_document_completeness_checker.repositories.AppUserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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

    private static final Logger log = LoggerFactory.getLogger(DatabaseUserDetailsService.class);

    private final AppUserRepository repository;
    private final PasswordEncoder passwordEncoder = PasswordEncoderFactories.createDelegatingPasswordEncoder();

    public DatabaseUserDetailsService(AppUserRepository repository) {
        this(repository, true);
    }

    public DatabaseUserDetailsService(AppUserRepository repository, boolean seedDemoUsers) {
        this.repository = repository;
        if (seedDemoUsers) {
            seedDefaultUsers();
        }
    }

    private void seedDefaultUsers() {
        log.warn("Seeding local demo accounts in app_users (non-prod profile only)");
        seedIfMissing("reviewer", "reviewer123", "Alex Morgan", "REVIEWER", LenderContextResolver.DEFAULT_LENDER_ID);
        seedIfMissing("officer", "officer123", "Nguyễn Minh Officer", "OFFICER", LenderContextResolver.DEFAULT_LENDER_ID);
        seedIfMissing("checker", "checker123", "Trần Quốc Checker", "CHECKER", LenderContextResolver.DEFAULT_LENDER_ID);
        seedIfMissing("customer", "customer123", "Khách hàng mẫu", "CUSTOMER", LenderContextResolver.DEFAULT_LENDER_ID);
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
        } catch (RuntimeException ex) {
            // Bảng có thể chưa tạo xong trong lần khởi động đầu tiên
            log.debug("Skipped demo user seed: {}", ex.getClass().getSimpleName());
        }
    }

    public boolean userExists(String username) {
        if (username == null || username.isBlank()) {
            return false;
        }
        return repository.existsById(username.trim());
    }

    public void registerCustomer(String username, String rawPassword, String fullName, String phone) {
        if (username == null || username.isBlank()) {
            throw new IllegalArgumentException("Username must not be blank");
        }
        if (rawPassword == null || rawPassword.length() < 6) {
            throw new IllegalArgumentException("Password must be at least 6 characters");
        }
        if (fullName == null || fullName.isBlank()) {
            throw new IllegalArgumentException("Full name must not be blank");
        }
        AppUser user = new AppUser();
        user.setUsername(username.trim());
        user.setPasswordHash(passwordEncoder.encode(rawPassword));
        user.setFullName(fullName.trim());
        user.setPhone(phone == null || phone.isBlank() ? null : phone.trim());
        user.setRole("CUSTOMER");
        user.setLenderId(LenderContextResolver.DEFAULT_LENDER_ID);
        user.setCreatedAt(Instant.now());
        repository.save(user);
    }

    @Override
    public UserDetails loadUserByUsername(String username) throws UsernameNotFoundException {
        if (username == null || username.isBlank()) {
            throw new UsernameNotFoundException("Invalid authentication credentials");
        }
        String trimmed = username.trim();
        AppUser user = repository.findById(trimmed)
                .orElseThrow(() -> new UsernameNotFoundException(
                        "User not found: " + PiiMaskingUtil.maskIdentifier(trimmed)));
        if (user.getPasswordHash() == null || user.getPasswordHash().isBlank()) {
            throw new UsernameNotFoundException("Invalid user credentials");
        }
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