package com.novaris.lifesimulator.service.simulation;

/** A {@link SimulationModel} together with what is known about its inputs. */
public record KnownModel(SimulationModel model, InputKnowledge knowledge) {

	public KnownModel {
		knowledge = knowledge == null ? InputKnowledge.FULL : knowledge;
	}

	/** A model whose data is complete by construction (every input counts as supplied). */
	public static KnownModel full(SimulationModel model) {
		return new KnownModel(model, InputKnowledge.FULL);
	}
}
