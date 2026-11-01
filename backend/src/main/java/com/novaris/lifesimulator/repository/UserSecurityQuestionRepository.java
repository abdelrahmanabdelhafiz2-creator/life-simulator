package com.novaris.lifesimulator.repository;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.novaris.lifesimulator.entity.UserSecurityQuestion;

public interface UserSecurityQuestionRepository extends JpaRepository<UserSecurityQuestion, UUID> {

	List<UserSecurityQuestion> findByUser_IdOrderByQuestionNumber(UUID userId);
}
