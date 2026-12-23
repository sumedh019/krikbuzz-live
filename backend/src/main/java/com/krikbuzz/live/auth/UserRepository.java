package com.krikbuzz.live.auth;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;
import java.util.UUID;

interface UserRepository extends Repository<User, UUID> {
    Optional<User> findByEmail(String email);

    @Query("select u.role from User u where u.id = :id")
    Optional<Role> findRoleById(UUID id);

    // Let the unique index decide concurrent registrations without aborting the transaction.
    @Transactional
    @Modifying
    @Query(value = """
            INSERT INTO krikbuzz.users (id, email, name, password_hash, role)
            VALUES (:id, :email, :name, :hash, :role)
            ON CONFLICT (email) DO NOTHING
            """, nativeQuery = true)
    int insert(UUID id, String email, String name, String hash, String role);
}
