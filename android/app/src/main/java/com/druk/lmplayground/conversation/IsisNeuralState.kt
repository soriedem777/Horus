package com.druk.lmplayground.conversation

/**
 * Visual state for the Ísis indicator. This is deliberately independent from
 * the inference engine and does not alter generation or session state.
 */
enum class IsisNeuralState {
    IDLE,
    THINKING,
    RESPONDING
}

/** Events emitted by the existing conversation-generation lifecycle. */
enum class IsisNeuralEvent {
    STARTED,
    THINKING_RESTARTED,
    RESPONSE_TOKEN,
    FINISHED,
    ABORTED
}

/** Pure transition function, kept separate so lifecycle mapping is testable. */
fun reduceIsisNeuralState(
    current: IsisNeuralState,
    event: IsisNeuralEvent
): IsisNeuralState = when (event) {
    IsisNeuralEvent.STARTED,
    IsisNeuralEvent.THINKING_RESTARTED -> IsisNeuralState.THINKING
    IsisNeuralEvent.RESPONSE_TOKEN -> when (current) {
        IsisNeuralState.IDLE,
        IsisNeuralState.THINKING,
        IsisNeuralState.RESPONDING -> IsisNeuralState.RESPONDING
    }
    IsisNeuralEvent.FINISHED,
    IsisNeuralEvent.ABORTED -> IsisNeuralState.IDLE
}
