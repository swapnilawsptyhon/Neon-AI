package com.example.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextFieldColors
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.travel.FlightBookingValidator
import com.example.ui.theme.CyberSurfaceElevated
import com.example.ui.theme.MistSlate
import com.example.ui.theme.NeonCoral
import com.example.ui.theme.NeonCyan
import com.example.ui.theme.ObsidianVoid
import com.example.ui.theme.StarlightWhite
import com.example.ui.theme.SubtleOutline

/**
 * Material 3 calendar-picker date field that prevents invalid/non-calendar input and
 * physically disables out-of-range dates (e.g. past departure dates or future dates of birth).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FlightDatePickerField(
    value: String,
    label: String,
    onDateSelected: (String) -> Unit,
    modifier: Modifier = Modifier,
    minDateIso: String? = FlightBookingValidator.todayIsoDate(),
    maxDateIso: String? = FlightBookingValidator.defaultDepartureDate(365),
    isError: Boolean = false,
    colors: TextFieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = NeonCyan,
        unfocusedBorderColor = SubtleOutline,
        errorBorderColor = NeonCoral,
        disabledTextColor = StarlightWhite,
        disabledBorderColor = if (isError) NeonCoral else SubtleOutline,
        disabledLabelColor = if (isError) NeonCoral else MistSlate,
        disabledTrailingIconColor = if (isError) NeonCoral else NeonCyan,
        focusedTextColor = StarlightWhite,
        unfocusedTextColor = StarlightWhite,
        focusedLabelColor = NeonCyan,
        unfocusedLabelColor = MistSlate,
        cursorColor = NeonCyan
    ),
    fieldTestTag: String? = null
) {
    var showPicker by remember { mutableStateOf(false) }

    val minMillis = remember(minDateIso) {
        minDateIso?.let { FlightBookingValidator.parseIsoDateToUtcMillis(it) }
    }
    val maxMillis = remember(maxDateIso) {
        maxDateIso?.let { FlightBookingValidator.parseIsoDateToUtcMillis(it) }
    }

    val fieldModifier = modifier
        .let { if (fieldTestTag != null) it.testTag(fieldTestTag) else it }

    Box(modifier = fieldModifier) {
        OutlinedTextField(
            value = value,
            onValueChange = { /* Driven strictly by calendar DatePicker */ },
            readOnly = true,
            enabled = false,
            label = { Text(label) },
            placeholder = { Text("Select date") },
            singleLine = true,
            isError = isError,
            trailingIcon = {
                Icon(
                    imageVector = Icons.Outlined.CalendarMonth,
                    contentDescription = "Open calendar for $label",
                    modifier = Modifier.size(18.dp)
                )
            },
            colors = OutlinedTextFieldDefaults.colors(
                disabledTextColor = StarlightWhite,
                disabledContainerColor = colors.unfocusedContainerColor,
                disabledBorderColor = if (isError) NeonCoral else SubtleOutline,
                disabledLabelColor = if (isError) NeonCoral else MistSlate,
                disabledPlaceholderColor = MistSlate,
                disabledTrailingIconColor = if (isError) NeonCoral else NeonCyan
            ),
            modifier = Modifier.fillMaxWidth()
        )
        // Transparent click overlay keeps the entire field a single accessible 48dp+ touch target
        Box(
            modifier = Modifier
                .matchParentSize()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = { showPicker = true }
                )
        )
    }

    if (showPicker) {
        val initialSelectedMillis = remember(value, minMillis, maxMillis) {
            val parsed = FlightBookingValidator.parseIsoDateToUtcMillis(value)
            when {
                parsed != null && (minMillis == null || parsed >= minMillis) && (maxMillis == null || parsed <= maxMillis) -> parsed
                minMillis != null -> minMillis
                else -> FlightBookingValidator.parseIsoDateToUtcMillis(FlightBookingValidator.todayIsoDate())
            }
        }
        val yearRange = remember(minDateIso, maxDateIso) {
            val minYear = minDateIso?.take(4)?.toIntOrNull() ?: 1905
            val maxYear = maxDateIso?.take(4)?.toIntOrNull() ?: 2100
            minYear..maxYear
        }
        val selectableDates = remember(minMillis, maxMillis) {
            object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long): Boolean {
                    if (minMillis != null && utcTimeMillis < minMillis) return false
                    if (maxMillis != null && utcTimeMillis > maxMillis) return false
                    return true
                }

                override fun isSelectableYear(year: Int): Boolean {
                    return year in yearRange
                }
            }
        }
        val pickerState = rememberDatePickerState(
            initialSelectedDateMillis = initialSelectedMillis,
            yearRange = yearRange,
            selectableDates = selectableDates
        )

        DatePickerDialog(
            onDismissRequest = { showPicker = false },
            colors = DatePickerDefaults.colors(containerColor = CyberSurfaceElevated),
            confirmButton = {
                TextButton(
                    onClick = {
                        pickerState.selectedDateMillis?.let { millis ->
                            onDateSelected(FlightBookingValidator.formatUtcMillisToIsoDate(millis))
                        }
                        showPicker = false
                    },
                    enabled = pickerState.selectedDateMillis != null,
                    modifier = Modifier.testTag("date_picker_confirm_button")
                ) {
                    Text("Select", color = if (pickerState.selectedDateMillis != null) NeonCyan else MistSlate)
                }
            },
            dismissButton = {
                TextButton(onClick = { showPicker = false }) {
                    Text("Cancel", color = MistSlate)
                }
            }
        ) {
            DatePicker(
                state = pickerState,
                colors = DatePickerDefaults.colors(
                    containerColor = CyberSurfaceElevated,
                    titleContentColor = StarlightWhite,
                    headlineContentColor = NeonCyan,
                    weekdayContentColor = MistSlate,
                    subheadContentColor = StarlightWhite,
                    yearContentColor = StarlightWhite,
                    currentYearContentColor = NeonCyan,
                    selectedYearContentColor = ObsidianVoid,
                    selectedYearContainerColor = NeonCyan,
                    dayContentColor = StarlightWhite,
                    disabledDayContentColor = MistSlate.copy(alpha = 0.35f),
                    selectedDayContentColor = ObsidianVoid,
                    selectedDayContainerColor = NeonCyan,
                    todayContentColor = NeonCyan,
                    todayDateBorderColor = NeonCyan,
                    dividerColor = SubtleOutline,
                    dateTextFieldColors = colors
                ),
                title = {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelLarge,
                        color = MistSlate
                    )
                }
            )
        }
    }
}
