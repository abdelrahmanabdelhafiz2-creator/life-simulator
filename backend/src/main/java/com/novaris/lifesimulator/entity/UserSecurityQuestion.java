package com.novaris.lifesimulator.entity;

import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;
import org.hibernate.annotations.UuidGenerator;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

@Entity
@Table(name = "user_security_questions",
		uniqueConstraints = {
				@UniqueConstraint(name = "user_security_questions_position_unique", columnNames = {"user_id", "question_number"}),
				@UniqueConstraint(name = "user_security_questions_question_unique", columnNames = {"user_id", "question_id"})
		})
public class UserSecurityQuestion {

	@Id
	@GeneratedValue
	@UuidGenerator(style = UuidGenerator.Style.RANDOM)
	@Column(name = "id", nullable = false, updatable = false)
	private UUID id;

	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "user_id", nullable = false)
	private User user;

	@Column(name = "question_number", nullable = false)
	private Short questionNumber;

	@Column(name = "question_id", nullable = false, length = 64)
	private String questionId;

	@Column(name = "answer_hash", nullable = false)
	private String answerHash;

	@CreationTimestamp
	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	@UpdateTimestamp
	@Column(name = "updated_at", nullable = false)
	private Instant updatedAt;

	public UserSecurityQuestion() {
	}

	public UUID getId() { return id; }
	public User getUser() { return user; }
	public void setUser(User user) { this.user = user; }
	public Short getQuestionNumber() { return questionNumber; }
	public void setQuestionNumber(Short questionNumber) { this.questionNumber = questionNumber; }
	public String getQuestionId() { return questionId; }
	public void setQuestionId(String questionId) { this.questionId = questionId; }
	public String getAnswerHash() { return answerHash; }
	public void setAnswerHash(String answerHash) { this.answerHash = answerHash; }
	public Instant getCreatedAt() { return createdAt; }
	public Instant getUpdatedAt() { return updatedAt; }
}
