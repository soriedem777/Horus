package com.druk.lmplayground.conversation

import org.junit.Assert.assertEquals
import org.junit.Test

class IsisNeuralStateTest {

    @Test
    fun generationMovesFromIdleThroughThinkingAndResponseBackToIdle() {
        val thinking = reduceIsisNeuralState(
            IsisNeuralState.IDLE,
            IsisNeuralEvent.STARTED
        )
        assertEquals(IsisNeuralState.THINKING, thinking)

        val responding = reduceIsisNeuralState(
            thinking,
            IsisNeuralEvent.RESPONSE_TOKEN
        )
        assertEquals(IsisNeuralState.RESPONDING, responding)

        assertEquals(
            IsisNeuralState.IDLE,
            reduceIsisNeuralState(responding, IsisNeuralEvent.FINISHED)
        )
    }

    @Test
    fun toolRoundThinkingRestartReturnsIndicatorToThinking() {
        val responding = IsisNeuralState.RESPONDING
        assertEquals(
            IsisNeuralState.THINKING,
            reduceIsisNeuralState(responding, IsisNeuralEvent.THINKING_RESTARTED)
        )
    }

    @Test
    fun abortedGenerationReturnsIndicatorToIdle() {
        assertEquals(
            IsisNeuralState.IDLE,
            reduceIsisNeuralState(IsisNeuralState.THINKING, IsisNeuralEvent.ABORTED)
        )
    }

    @Test
    fun responseCanStartDirectlyWhenThinkingIsDisabled() {
        assertEquals(
            IsisNeuralState.RESPONDING,
            reduceIsisNeuralState(
                IsisNeuralState.THINKING,
                IsisNeuralEvent.RESPONSE_TOKEN
            )
        )
    }
}
