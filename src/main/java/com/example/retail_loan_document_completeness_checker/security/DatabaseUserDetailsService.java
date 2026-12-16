package com.example.retail_loan_document_completeness_checker.security;

import com.example.retail_loan_document_completeness_checker.models.AppUser;
import com.example.retail_loan_document_completeness_checker.repositories.AppUserRepository;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.Instant;

/**
 * SQL Server-backed UserDetailsService so registered customer accounts persist across restarts (RFP SEC 01).
 */
public class DatabaseUserDetailsService implements UserDetailsService {

    private final AppUserRepository repository;
    private final PasswordEncoder passwordEncoder = PasswordEncoderFactories.createDelegatingPasswordEncoder();

    public DatabaseUserDetailsService(AppUserRepository repository) {
        this.repository = repository;
        seedDefaultUsers();
    }

    private void seedDefaultUsers() {
        seedIfMissing("reviewer", "reviewer123", "Alex Morgan", "REVIEWER", "UNIT-BANK-VN");
        seedIfMissing("officer", "officer123", "Nguyễn Minh Officer", "OFFICER", "UNIT-BANK-VN");
        seedIfMissing("customer", "customer123", "Khách hàng mẫu", "CUSTOMER", "UNIT-BANK-VN");
        seedIfMissing("079099001234", "customer123", "Nguyễn Văn A", "CUSTOMER", "UNIT-BANK-VN");
    }

    private void seedIfMissing(String username, String rawPassword, String fullName, String role, String lenderId) {
        try {
            if (!repository.existsById(username)) {
                AppUser user = new AppUser();
                user.setUsername(username);
                user.setPasswordHash(passwordEncoder.encode(rawPassword));
                user.setFullName(fullName);
                user.setRole(role);
                user.setLenderId(lenderId);
                user.setCreatedAt(Instant.now());
                repository.save(user);
            }
        } catch (RuntimeException ignored) {
            // Table may not exist yet on first bootstrap before Hibernate DDL completes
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
        user.setLenderId("UNIT-BANK-VN");
        user.setCreatedAt(Instant.now());
        repository.save(user);
    }

    @Override
    public UserDetails loadUserByUsername(String username) throws UsernameNotFoundException {
        AppUser user = repository.findById(username)
                .orElseThrow(() -> new UsernameNotFoundException("User not found: " + username));
        return User.withUsername(user.getUsername())
                .password(user.getPasswordHash())
                .roles(user.getRole())
                .build();
    }
}
