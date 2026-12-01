package vn.somay

import android.app.DatePickerDialog
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate

val Paper = Color(0xFFFAF8F2)
val SurfaceWhite = Color(0xFFFFFEFA)
val Ink = Color(0xFF212923)
val SecondaryInk = Color(0xFF505B52)
val Green = Color(0xFF285747)
val SoftGreen = Color(0xFFE1EDE3)
val Rule = Color(0xFFDBDCD2)
val UrgentInk = Color(0xFF903E23)

private val colors = lightColorScheme(
    primary = Green,
    onPrimary = Color.White,
    primaryContainer = SoftGreen,
    onPrimaryContainer = Ink,
    secondary = SecondaryInk,
    background = Paper,
    onBackground = Ink,
    surface = SurfaceWhite,
    onSurface = Ink,
    surfaceVariant = Color(0xFFF0EFE7),
    onSurfaceVariant = SecondaryInk,
    outline = Color(0xFF798276),
    outlineVariant = Rule,
    error = Color(0xFF9C3026),
)

private val shapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp),
)

private val type = Typography(
    headlineLarge = TextStyle(fontWeight = FontWeight.Bold, fontSize = 23.sp, lineHeight = 29.sp),
    headlineMedium = TextStyle(fontWeight = FontWeight.Bold, fontSize = 20.sp, lineHeight = 26.sp),
    titleLarge = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 19.sp, lineHeight = 25.sp),
    titleMedium = TextStyle(fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = TextStyle(fontSize = 15.sp, lineHeight = 21.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 19.sp),
    bodySmall = TextStyle(fontSize = 12.5.sp, lineHeight = 17.sp),
    labelLarge = TextStyle(fontSize = 14.sp, lineHeight = 19.sp, fontWeight = FontWeight.SemiBold),
    labelMedium = TextStyle(fontSize = 12.5.sp, lineHeight = 17.sp),
)

@Composable
fun SoMayTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = colors, shapes = shapes, typography = type) {
        Surface(modifier = Modifier.fillMaxSize(), color = Paper, content = content)
    }
}

@Composable
fun Screen(
    footer: (@Composable ColumnScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 760.dp).fillMaxSize()) {
            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())
                    .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                content = content,
            )
            if (footer != null) {
                HorizontalDivider(color = Rule)
                Column(
                    Modifier.fillMaxWidth().background(Paper).padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    content = footer,
                )
            }
        }
    }
}

@Composable
fun Heading(text: String) = Text(text, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineLarge)

@Composable
fun Subheading(text: String) = Text(text, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)

@Composable
fun PrimaryAction(label: String, onClick: () -> Unit, enabled: Boolean = true) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        shape = MaterialTheme.shapes.small,
    ) { Text(label) }
}

@Composable
fun SecondaryAction(label: String, onClick: () -> Unit, enabled: Boolean = true) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth().heightIn(min = 46.dp),
        shape = MaterialTheme.shapes.small,
    ) { Text(label) }
}

@Composable
fun PaperBox(
    containerColor: Color = SurfaceWhite,
    borderColor: Color = Rule,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.small,
        color = containerColor,
        border = BorderStroke(1.dp, borderColor),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
    }
}

@Composable
fun Hint(text: String) {
    Text(text, color = SecondaryInk, style = MaterialTheme.typography.bodyMedium)
}

@Composable
fun FormProblem(text: String) {
    if (text.isNotEmpty()) {
        Text(text, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error)
    }
}

@Composable
fun FormField(
    label: String,
    value: String,
    onValue: (String) -> Unit,
    modifier: Modifier = Modifier.fillMaxWidth(),
    numeric: Boolean = false,
    multiline: Boolean = false,
    enabled: Boolean = true,
) {
    OutlinedTextField(
        value = value,
        onValueChange = { text ->
            onValue(if (numeric) text.filter { it in '0'..'9' } else text)
        },
        label = { Text(label) },
        enabled = enabled,
        modifier = modifier,
        textStyle = MaterialTheme.typography.bodyLarge,
        keyboardOptions = KeyboardOptions(keyboardType = if (numeric) KeyboardType.Number else KeyboardType.Text),
        singleLine = !multiline,
        maxLines = if (multiline) 4 else 1,
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = SurfaceWhite,
            unfocusedContainerColor = SurfaceWhite,
        ),
    )
}

@Composable
fun MoneyField(
    label: String,
    value: String,
    onValue: (String) -> Unit,
    modifier: Modifier = Modifier.fillMaxWidth(),
    enabled: Boolean = true,
) {
    val parsed = value.toLongOrNull()
    val canMultiply = enabled && parsed != null && parsed in 1L..(Long.MAX_VALUE / 1000L)
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FormField(
                label = label,
                value = value,
                onValue = onValue,
                modifier = Modifier.weight(1f),
                numeric = true,
                enabled = enabled,
            )
            OutlinedButton(
                onClick = { if (parsed != null) onValue((parsed * 1000L).toString()) },
                enabled = canMultiply,
                shape = MaterialTheme.shapes.small,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                modifier = Modifier.padding(top = 6.dp).height(48.dp),
            ) {
                Text("×1.000", fontWeight = FontWeight.SemiBold)
            }
        }
        if (value.isNotBlank()) {
            when {
                parsed == null -> Text(
                    "Số tiền quá lớn",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
                parsed > 0L -> Text(
                    "= ${money(parsed)}",
                    color = Green,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                else -> Text("= ${money(0)}", color = SecondaryInk, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
fun DateButton(day: Long, onDay: (Long) -> Unit, title: String, enabled: Boolean = true) {
    val context = LocalContext.current
    OutlinedButton(
        onClick = { pickDate(context, day, onDay) },
        enabled = enabled,
        shape = MaterialTheme.shapes.small,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
    ) {
        Icon(Icons.Default.DateRange, contentDescription = null, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text("$title ${fullDate(day)}")
    }
}

internal fun pickDate(context: Context, day: Long, onDay: (Long) -> Unit) {
    val date = LocalDate.ofEpochDay(day)
    val dialog = DatePickerDialog(context, { _, year, month, dayOfMonth ->
        onDay(LocalDate.of(year, month + 1, dayOfMonth).toEpochDay())
    }, date.year, date.monthValue - 1, date.dayOfMonth)
    val endOfToday = LocalDate.now().atTime(23, 59, 59, 999_000_000)
        .atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
    dialog.datePicker.maxDate = endOfToday
    dialog.show()
    dialog.getButton(DatePickerDialog.BUTTON_POSITIVE).text = "Chọn"
    dialog.getButton(DatePickerDialog.BUTTON_NEGATIVE).text = "Hủy"
}

@Composable
fun PeriodBar(
    backLabel: String,
    nextLabel: String,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    nextEnabled: Boolean,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = SurfaceWhite,
        border = BorderStroke(1.dp, Rule),
        shadowElevation = 1.dp,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 2.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onPrevious, enabled = enabled, modifier = Modifier.size(40.dp)) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = backLabel, modifier = Modifier.size(18.dp))
            }
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { content() }
            IconButton(onClick = onNext, enabled = enabled && nextEnabled, modifier = Modifier.size(40.dp)) {
                Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = nextLabel, modifier = Modifier.size(18.dp))
            }
        }
    }
}

@Composable
fun Confirm(
    title: String,
    message: String,
    action: String,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
    enabled: Boolean = true,
) {
    AlertDialog(
        onDismissRequest = { if (enabled) onCancel() },
        title = { Text(title) },
        text = { Text(message) },
        confirmButton = { TextButton(onClick = onConfirm, enabled = enabled) { Text(action) } },
        dismissButton = { TextButton(onClick = onCancel, enabled = enabled) { Text("Quay lại") } },
    )
}

fun sizeLabel(size: String) = if (size.isBlank()) "Không ghi size" else "Size $size"

@Composable
fun UrgentMark() {
    Text("Hàng gấp", style = MaterialTheme.typography.labelMedium, color = UrgentInk, modifier = Modifier.padding(start = 8.dp))
}
