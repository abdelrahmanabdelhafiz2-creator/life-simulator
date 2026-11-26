package com.novaris.lifesimulator.service.decision;

import java.util.UUID;

import com.novaris.lifesimulator.service.decision.DecisionFields.FieldInput;
import com.novaris.lifesimulator.service.decision.DecisionFields.Scope;

/**
 * One change to a decision sheet, already parsed but not yet applied. It comes either from the extraction of a chat
 * message ({@code itemName} identifies the item) or from the user's table ({@code itemId} does). Whether it is applied,
 * left unchanged, rejected or turned into a conflict is decided by {@link DecisionInputService} under a lock.
 *
 * @param scope      SHEET for a sheet field, otherwise the kind of item the change is about
 * @param correction true when the user explicitly corrected or retracted something (the only way a chat statement may
 *                   replace a different value that is already recorded)
 */
public record ProposedChange(
		Scope scope,
		UUID itemId,
		String itemName,
		String field,
		Action action,
		FieldInput value,
		String certainty,
		boolean correction,
		String evidence) {

	public enum Action { SET, MARK_UNKNOWN, MARK_NOT_APPLICABLE, CLEAR, ADD_ITEM, REMOVE_ITEM }
}
