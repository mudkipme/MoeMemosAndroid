package me.mudkip.moememos.ui.page.memoinput

import android.text.format.DateFormat
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccessTime
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import me.mudkip.moememos.R
import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

internal fun instantToUtcDateMillis(instant: Instant, zoneId: ZoneId = ZoneId.systemDefault()): Long {
    return instant.atZone(zoneId)
        .toLocalDate()
        .atStartOfDay(ZoneOffset.UTC)
        .toInstant()
        .toEpochMilli()
}

internal fun combineDateAndTime(
    selectedUtcDateMillis: Long,
    hour: Int,
    minute: Int,
    initialInstant: Instant,
    zoneId: ZoneId = ZoneId.systemDefault(),
): Instant {
    val initialLocal = initialInstant.atZone(zoneId)
    val date = Instant.ofEpochMilli(selectedUtcDateMillis).atZone(ZoneOffset.UTC).toLocalDate()
    val second = if (hour == initialLocal.hour && minute == initialLocal.minute) initialLocal.second else 0
    return LocalDateTime.of(date, LocalTime.of(hour, minute, second))
        .atZone(zoneId)
        .toInstant()
}

internal fun formatMemoDateTime(
    instant: Instant,
    zoneId: ZoneId = ZoneId.systemDefault(),
    locale: Locale = Locale.getDefault(),
): String {
    val formatter = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
        .withLocale(locale)
    return instant.atZone(zoneId).format(formatter)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MemoDateTimeDialog(
    initialDate: Instant,
    onConfirm: (Instant) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val zoneId = remember { ZoneId.systemDefault() }
    val initialLocal = remember(initialDate, zoneId) { initialDate.atZone(zoneId) }
    val initialDateMillis = remember(initialDate, zoneId) { instantToUtcDateMillis(initialDate, zoneId) }

    val datePickerState = rememberDatePickerState(initialSelectedDateMillis = initialDateMillis)
    val timePickerState = rememberTimePickerState(
        initialHour = initialLocal.hour,
        initialMinute = initialLocal.minute,
        is24Hour = DateFormat.is24HourFormat(context),
    )

    var showTimeStep by rememberSaveable { mutableStateOf(false) }
    var useTimeInput by rememberSaveable { mutableStateOf(false) }

    if (!showTimeStep) {
        DatePickerDialog(
            onDismissRequest = onDismiss,
            confirmButton = {
                TextButton(
                    enabled = datePickerState.selectedDateMillis != null,
                    onClick = { showTimeStep = true },
                ) {
                    Text(stringResource(R.string.next))
                }
            },
            dismissButton = {
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.cancel))
                }
            },
        ) {
            DatePicker(state = datePickerState)
        }
    } else {
        Dialog(
            onDismissRequest = onDismiss,
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Surface(
                shape = MaterialTheme.shapes.extraLarge,
                tonalElevation = 6.dp,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier
                    .padding(16.dp)
                    .width(IntrinsicSize.Min),
            ) {
                Column(
                    modifier = Modifier
                        .padding(24.dp)
                        .verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = stringResource(R.string.select_time),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 20.dp),
                    )
                    if (useTimeInput) {
                        TimeInput(state = timePickerState)
                    } else {
                        TimePicker(state = timePickerState)
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val toggleLabel = stringResource(
                            if (useTimeInput) R.string.switch_to_clock_input else R.string.switch_to_text_input
                        )
                        IconButton(onClick = { useTimeInput = !useTimeInput }) {
                            Icon(
                                imageVector = if (useTimeInput) Icons.Outlined.AccessTime else Icons.Outlined.Keyboard,
                                contentDescription = toggleLabel,
                            )
                        }
                        Spacer(modifier = Modifier.weight(1f))
                        TextButton(onClick = { showTimeStep = false }) {
                            Text(stringResource(R.string.back))
                        }
                        TextButton(
                            onClick = {
                                val selectedMillis = datePickerState.selectedDateMillis ?: initialDateMillis
                                onConfirm(
                                    combineDateAndTime(
                                        selectedUtcDateMillis = selectedMillis,
                                        hour = timePickerState.hour,
                                        minute = timePickerState.minute,
                                        initialInstant = initialDate,
                                        zoneId = zoneId,
                                    )
                                )
                            }
                        ) {
                            Text(stringResource(R.string.save))
                        }
                    }
                }
            }
        }
    }
}
