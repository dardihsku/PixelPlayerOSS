package com.lostf1sh.pixelplayeross.presentation.recap

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.lostf1sh.pixelplayeross.data.stats.RecapPeriod
import com.lostf1sh.pixelplayeross.data.stats.RecapPeriodType
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Select a calendar period; weeks are displayed as date ranges. */
@Composable
fun RecapPeriodPicker(
    onDismiss: () -> Unit,
    onSelect: (RecapPeriod) -> Unit,
    today: LocalDate = LocalDate.now()
) {
    var type by rememberSaveable { mutableStateOf(RecapPeriodType.YEAR) }
    var year by rememberSaveable { mutableIntStateOf(today.year) }
    var month by rememberSaveable { mutableIntStateOf(today.monthValue) }
    val date = LocalDate.of(year, month, 1)
    val locale = Locale.getDefault()
    val format = DateTimeFormatter.ofPattern("MMM d, yyyy", locale)
    val monthFormat = DateTimeFormatter.ofPattern("MMMM yyyy", locale)
    val periods = remember(type, year, month, today) {
        when (type) {
            RecapPeriodType.ALL_TIME -> listOf(RecapPeriod(type, today))
            RecapPeriodType.YEAR -> listOf(RecapPeriod(type, date))
            RecapPeriodType.MONTH -> (1..12).map { date.withMonth(it) }
                .filter { it <= today }.map { RecapPeriod(type, it) }
            RecapPeriodType.WEEK -> (1..date.lengthOfMonth()).map { date.withDayOfMonth(it) }
                .filter { it <= today }.map { RecapPeriod(type, it) }
                .distinctBy { it.startDate }.asReversed()
            RecapPeriodType.DAY -> (1..date.lengthOfMonth()).map { date.withDayOfMonth(it) }
                .filter { it <= today }.map { RecapPeriod(type, it) }.asReversed()
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Listening recap") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                RecapPeriodType.values().forEach { option ->
                    FilterChip(
                        selected = type == option,
                        onClick = { type = option },
                        label = { Text(when (option) {
                            RecapPeriodType.ALL_TIME -> "All time"
                            RecapPeriodType.YEAR -> "Year"
                            RecapPeriodType.MONTH -> "Month"
                            RecapPeriodType.WEEK -> "Week"
                            RecapPeriodType.DAY -> "Day"
                        }) }
                    )
                }
                }
                if (type != RecapPeriodType.ALL_TIME) {
                    Row {
                        TextButton(onClick = { year--; month = month.coerceIn(1, 12) }, enabled = year > 1900) { Text("‹") }
                        TextButton(onClick = { year++; if (year == today.year) month = minOf(month, today.monthValue) }, enabled = year < today.year) { Text(year.toString()) }
                        TextButton(onClick = { year++; if (year == today.year) month = minOf(month, today.monthValue) }, enabled = year < today.year) { Text("›") }
                    }
                    
                    if (type == RecapPeriodType.WEEK || type == RecapPeriodType.DAY) {
                        Row {
                            TextButton(onClick = { month-- }, enabled = month > 1) { Text("‹") }
                            Text(monthFormat.format(date))
                            TextButton(onClick = { month++ }, enabled = month < 12 && (year < today.year || month < today.monthValue)) { Text("›") }
                        }
                    }
                }
                LazyColumn(Modifier.heightIn(max = 240.dp)) {
                    items(periods) { period ->
                        TextButton(onClick = { onSelect(period) }, modifier = Modifier.fillMaxWidth()) {
                            Text(when (period.type) {
                                RecapPeriodType.ALL_TIME -> "All time"
                                RecapPeriodType.YEAR -> period.date.year.toString()
                                RecapPeriodType.MONTH -> monthFormat.format(period.date)
                                RecapPeriodType.DAY -> format.format(period.date)
                                RecapPeriodType.WEEK -> format.format(period.startDate!!) + " – " + format.format(period.endDateInclusive!!)
                            })
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )
}

