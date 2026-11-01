package com.novaris.lifesimulator.dto.recovery;

import java.util.List;

public record RecoveryStartResponse(String recoverySession, List<SecurityQuestion> questions) {
	
	public record SecurityQuestion(String id, String text) {
	}
}