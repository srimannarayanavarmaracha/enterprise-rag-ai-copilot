package com.srimannarayana.rag.rag;

import com.srimannarayana.rag.domain.UserAccount;
import com.srimannarayana.rag.domain.UserRole;
import com.srimannarayana.rag.repository.UserAccountRepository;

import java.util.Comparator;
import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AdminUserService {

    private final UserAccountRepository userAccountRepository;

    public AdminUserService(
            UserAccountRepository userAccountRepository
    ) {
        this.userAccountRepository = userAccountRepository;
    }

    @Transactional(readOnly = true)
    public List<UserAccount> findAllUsers() {
        return userAccountRepository.findAll()
                .stream()
                .sorted(Comparator.comparing(UserAccount::getId))
                .toList();
    }

    @Transactional
    public UserAccount updateRole(
            Long targetUserId,
            UserRole requestedRole,
            String actingEmail
    ) {

        if (requestedRole == null) {
            throw new IllegalArgumentException(
                    "A target role is required"
            );
        }

        if (actingEmail == null || actingEmail.isBlank()) {
            throw new IllegalArgumentException(
                    "Authenticated administrator is required"
            );
        }

        if (requestedRole == UserRole.SUPER_ADMIN) {
            throw new IllegalArgumentException(
                    "SUPER_ADMIN cannot be assigned through this API"
            );
        }

        UserAccount target = userAccountRepository.findById(targetUserId)
                .orElseThrow(() -> new IllegalArgumentException(
                        "User account not found"
                ));

        if (target.getEmail().equalsIgnoreCase(actingEmail)) {
            throw new IllegalArgumentException(
                    "Administrators cannot change their own role"
            );
        }

        if (target.getRole() == UserRole.SUPER_ADMIN) {
            throw new IllegalArgumentException(
                    "SUPER_ADMIN accounts cannot be modified through this API"
            );
        }

        target.setRole(requestedRole);

        return userAccountRepository.save(target);
    }
}