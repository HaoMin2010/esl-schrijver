package com.example.eslschrijver.ui

import androidx.core.view.isVisible
import com.example.eslschrijver.ble.TagState
import com.example.eslschrijver.databinding.ViewStatusBinding

/** Toont voortgang, resultaat of een fout met de knop Opnieuw. */
fun ViewStatusBinding.show(state: TagState) {
    root.isVisible = state != TagState.Idle
    progress.isVisible = state is TagState.Busy
    retryButton.isVisible = state is TagState.Failed
    when (state) {
        TagState.Idle -> Unit
        is TagState.Busy -> {
            statusText.text = state.text
            val percent = state.percent
            if (percent == null) {
                if (!progress.isIndeterminate) {
                    progress.isVisible = false
                    progress.isIndeterminate = true
                    progress.isVisible = true
                }
            } else {
                progress.isIndeterminate = false
                progress.progress = percent
            }
        }
        is TagState.Lit -> statusText.text = state.text
        is TagState.Done -> statusText.text = state.text
        is TagState.Failed -> statusText.text = state.text
    }
}