package com.tre.identity.repository;

import com.tre.identity.entity.AppUser;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AppUserRepository extends JpaRepository<AppUser, Long> {
    Optional<AppUser> findByUsername(String username);

    @Query("select u from AppUser u where (:q is null or u.username like concat('%', :q, '%')"
            + " or lower(u.displayName) like lower(concat('%', :q, '%')) or u.employeeCode = :q)"
            + " and (:status is null or u.status = :status)")
    Page<AppUser> search(@Param("q") String q, @Param("status") String status, Pageable pageable);
}
