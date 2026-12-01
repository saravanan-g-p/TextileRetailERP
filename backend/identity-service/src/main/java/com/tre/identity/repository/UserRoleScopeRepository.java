package com.tre.identity.repository;

import com.tre.identity.entity.UserRoleScope;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface UserRoleScopeRepository extends JpaRepository<UserRoleScope, Long> {
    List<UserRoleScope> findByUserIdOrderByIdAsc(Long userId);
}
