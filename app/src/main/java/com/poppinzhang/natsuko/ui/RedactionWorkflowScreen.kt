package com.poppinzhang.natsuko.ui

import android.graphics.Bitmap
import android.graphics.Rect
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.poppinzhang.natsuko.R
import com.poppinzhang.natsuko.model.UiText
import com.poppinzhang.natsuko.processing.RedactionStyleRegistry
import com.poppinzhang.natsuko.processing.RedactionStyleRenderer

sealed interface RedactionState {
    data object Loading : RedactionState
    data object Recognizing : RedactionState
    data class Failed(val message: UiText) : RedactionState
    data class Review(
        val bitmap: Bitmap,
        val regions: List<Rect>,
        val notice: UiText?,
        val style: RedactionStyleRenderer = RedactionStyleRegistry.defaultStyle,
    ) : RedactionState
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RedactionWorkflowScreen(
    state: RedactionState,
    onBack: () -> Unit,
    onRepick: () -> Unit,
    onAdd: (RedactionState.Review, Rect) -> Unit,
    onRemove: (RedactionState.Review, Int) -> Unit,
    onExport: (RedactionState.Review) -> Unit,
    onStyleChange: (RedactionState.Review, RedactionStyleRenderer) -> Unit = { _, _ -> },
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.feature_sensitive_redaction), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.main_back)) }
                },
                actions = {
                    TextButton(onClick = onRepick) { Text(stringResource(R.string.main_select_again)) }
                },
            )
        },
    ) { padding ->
        if (state is RedactionState.Review) {
            Column(Modifier.fillMaxSize().padding(padding)) {
                state.notice?.let {
                    Text(it.asString(), Modifier.padding(horizontal = 16.dp, vertical = 4.dp), style = MaterialTheme.typography.bodyMedium)
                }
                SensitiveRedactionScreen(
                    bitmap = state.bitmap,
                    regions = state.regions,
                    onAdd = { onAdd(state, it) },
                    onRemove = { onRemove(state, it) },
                    onExport = { onExport(state) },
                    style = state.style,
                    onStyleChange = { onStyleChange(state, it) },
                )
            }
        } else {
            Column(
                Modifier.fillMaxSize().padding(padding).padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
            ) {
                if (state is RedactionState.Failed) {
                    Text(state.message.asString())
                } else {
                    CircularProgressIndicator()
                    Text(stringResource(if (state == RedactionState.Loading) R.string.redaction_loading else R.string.redaction_recognizing))
                }
            }
        }
    }
}
