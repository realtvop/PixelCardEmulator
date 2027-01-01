package io.github.realtvop.pixelcardemulator

import android.nfc.NfcAdapter
import android.nfc.NfcManager
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import java.util.concurrent.atomic.AtomicReference

private enum class WriteStage { Confirm, Waiting, Writing, Verify, Verified, Failed }

/** Guides the user through writing [targetUidHex] to a blank or rewritable CUID/Gen2 MIFARE Classic card. */
@Composable
internal fun WriteUidDialog(
    targetUidHex: String,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val adapter = remember(context) { context.getSystemService(NfcManager::class.java)?.defaultAdapter }
    val haptics = LocalHapticFeedback.current
    val targetUid = remember(targetUidHex) { targetUidHex.hexToBytes() }

    var stage by rememberSaveable { mutableStateOf(WriteStage.Confirm) }
    // Read from the NFC callback thread without touching Compose state off the main thread.
    val stageRef = remember { AtomicReference(stage) }
    var customKeyVisible by rememberSaveable { mutableStateOf(false) }
    var customKey by rememberSaveable { mutableStateOf(DefaultSector0KeyHex) }
    var failureRes by rememberSaveable { mutableStateOf<Int?>(null) }
    val sectorKey = if (customKeyVisible) customKey else DefaultSector0KeyHex

    fun moveTo(next: WriteStage) {
        stageRef.set(next)
        stage = next
    }

    val readerEnabled = stage == WriteStage.Waiting || stage == WriteStage.Writing || stage == WriteStage.Verify

    DisposableEffect(readerEnabled, activity, adapter) {
        if (!readerEnabled) return@DisposableEffect onDispose {}
        if (activity == null || adapter == null) {
            failureRes = R.string.nfc_unavailable
            moveTo(WriteStage.Failed)
            return@DisposableEffect onDispose {}
        }
        if (!adapter.isEnabled) {
            failureRes = R.string.nfc_disabled
            moveTo(WriteStage.Failed)
            return@DisposableEffect onDispose {}
        }

        val callback = NfcAdapter.ReaderCallback { tag ->
            when (stageRef.get()) {
                WriteStage.Waiting -> {
                    if (stageRef.compareAndSet(WriteStage.Waiting, WriteStage.Writing)) {
                        activity.runOnUiThread { moveTo(WriteStage.Writing) }
                        // MIFARE Classic I/O runs on the reader callback thread while the tag is connected.
                        val result = MagicCardWriter.write(tag, targetUid, sectorKey)
                        activity.runOnUiThread {
                            when (result) {
                                UidWriteResult.Written -> moveTo(WriteStage.Verify)
                                is UidWriteResult.Failed -> {
                                    failureRes = result.reason.messageRes()
                                    moveTo(WriteStage.Failed)
                                }
                            }
                        }
                    }
                }
                WriteStage.Verify -> {
                    val matches = tag.id.contentEquals(targetUid)
                    activity.runOnUiThread {
                        if (stageRef.get() != WriteStage.Verify) return@runOnUiThread
                        if (matches) {
                            moveTo(WriteStage.Verified)
                            haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                        } else {
                            failureRes = R.string.write_uid_verify_mismatch
                            moveTo(WriteStage.Failed)
                        }
                    }
                }
                else -> Unit
            }
        }
        adapter.enableReaderMode(
            activity,
            callback,
            NfcAdapter.FLAG_READER_NFC_A or
                NfcAdapter.FLAG_READER_SKIP_NDEF_CHECK or
                NfcAdapter.FLAG_READER_NO_PLATFORM_SOUNDS,
            null,
        )
        onDispose { runCatching { adapter.disableReaderMode(activity) } }
    }

    val titleRes = when (stage) {
        WriteStage.Verified -> R.string.write_uid_success
        WriteStage.Failed -> R.string.write_uid_failed_title
        else -> R.string.write_uid_title
    }

    AlertDialog(
        onDismissRequest = { if (stage != WriteStage.Writing) onDismiss() },
        icon = { Icon(painterResource(R.drawable.ic_contactless), contentDescription = null) },
        title = { Text(stringResource(titleRes)) },
        text = {
            when (stage) {
                WriteStage.Confirm -> Column {
                    Text(stringResource(R.string.write_uid_explanation))
                    if (customKeyVisible) {
                        Spacer(Modifier.height(12.dp))
                        TextField(
                            value = customKey,
                            onValueChange = { value ->
                                customKey = value.uppercase().filter { it in "0123456789ABCDEF" }.take(12)
                            },
                            modifier = Modifier.fillMaxWidth(),
                            textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace),
                            label = { Text(stringResource(R.string.sector_key)) },
                            keyboardOptions = KeyboardOptions(
                                capitalization = KeyboardCapitalization.Characters,
                                autoCorrectEnabled = false,
                                keyboardType = KeyboardType.Ascii,
                                imeAction = ImeAction.Done,
                            ),
                            singleLine = true,
                            shape = TextFieldDefaults.roundedShape,
                            colors = TextFieldDefaults.tonalColors(),
                        )
                    }
                }
                WriteStage.Waiting -> DialogMessage(stringResource(R.string.write_uid_waiting))
                WriteStage.Writing -> Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 3.dp)
                    Spacer(Modifier.width(12.dp))
                    Text(stringResource(R.string.write_uid_writing))
                }
                WriteStage.Verify -> DialogMessage(stringResource(R.string.write_uid_verify))
                WriteStage.Verified -> DialogMessage(stringResource(R.string.write_uid_verified))
                WriteStage.Failed -> DialogMessage(
                    stringResource(failureRes ?: R.string.nfc_operation_failed),
                    error = true,
                )
            }
        },
        confirmButton = {
            when (stage) {
                WriteStage.Confirm -> TextButton(
                    onClick = { moveTo(WriteStage.Waiting) },
                    shapes = ButtonDefaults.shapes(),
                    enabled = parseSectorKey(sectorKey) != null,
                ) {
                    Text(stringResource(R.string.write))
                }
                WriteStage.Verify, WriteStage.Verified, WriteStage.Failed -> TextButton(
                    onClick = onDismiss,
                    shapes = ButtonDefaults.shapes(),
                ) {
                    Text(stringResource(R.string.ok))
                }
                WriteStage.Waiting, WriteStage.Writing -> Unit
            }
        },
        dismissButton = {
            when (stage) {
                WriteStage.Confirm -> Row {
                    TextButton(
                        onClick = onDismiss,
                        shapes = ButtonDefaults.shapes(),
                    ) {
                        Text(stringResource(R.string.cancel))
                    }
                    TextButton(
                        onClick = { customKeyVisible = !customKeyVisible },
                        shapes = ButtonDefaults.shapes(),
                    ) {
                        Text(
                            stringResource(
                                if (customKeyVisible) R.string.default_key else R.string.custom_key,
                            ),
                        )
                    }
                }
                WriteStage.Waiting -> TextButton(
                    onClick = onDismiss,
                    shapes = ButtonDefaults.shapes(),
                ) {
                    Text(stringResource(R.string.cancel))
                }
                else -> Unit
            }
        },
    )
}

@Composable
private fun DialogMessage(text: String, error: Boolean = false) {
    Text(
        text = text,
        modifier = Modifier.fillMaxWidth(),
        color = if (error) MaterialTheme.colorScheme.error else Color.Unspecified,
        textAlign = TextAlign.Center,
    )
}

@StringRes
private fun UidWriteFailure.messageRes(): Int = when (this) {
    UidWriteFailure.NotMifareClassic -> R.string.write_uid_not_mifare_classic
    UidWriteFailure.UnsupportedCardUid -> R.string.write_uid_unsupported_card
    UidWriteFailure.UnsupportedTargetUid -> R.string.write_uid_unsupported_target
    UidWriteFailure.InvalidKey -> R.string.write_uid_invalid_key
    UidWriteFailure.AuthenticationFailed -> R.string.write_uid_auth_failed
    UidWriteFailure.NotWritable -> R.string.write_uid_not_writable
    UidWriteFailure.VerificationFailed -> R.string.write_uid_verification_failed
    UidWriteFailure.ConnectionFailed -> R.string.write_uid_connection_failed
}
