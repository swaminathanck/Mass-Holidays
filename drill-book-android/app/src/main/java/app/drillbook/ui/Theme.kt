package app.drillbook.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Build
import android.speech.RecognizerIntent
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * UEMS colors as Material roles. Components read MaterialTheme.colorScheme (and [Extra] for
 * success and warning), never raw hex, so the dark theme is designed rather than inverted.
 */
private val Light = lightColorScheme(
    primary = Color(0xFF006AFF), onPrimary = Color.White,
    primaryContainer = Color(0xFFE0EDFF), onPrimaryContainer = Color(0xFF003C91),
    secondaryContainer = Color(0xFFE0EDFF), onSecondaryContainer = Color(0xFF003C91),
    background = Color(0xFFEBF4FF), onBackground = Color(0xFF15181E),
    surface = Color.White, onSurface = Color(0xFF15181E),
    surfaceContainer = Color(0xFFF4F8FE), surfaceVariant = Color(0xFFF4F8FE), onSurfaceVariant = Color(0xFF55607A),
    outline = Color(0xFFD5DEEC), outlineVariant = Color(0xFFE3E9F3), error = Color(0xFFB3261E),
)
private val Dark = darkColorScheme(
    primary = Color(0xFF8AB6FF), onPrimary = Color(0xFF00285C),
    primaryContainer = Color(0xFF1E3A66), onPrimaryContainer = Color(0xFFD6E4FF),
    secondaryContainer = Color(0xFF1E3A66), onSecondaryContainer = Color(0xFFD6E4FF),
    background = Color(0xFF0E131C), onBackground = Color(0xFFE6EAF2),
    surface = Color(0xFF182030), onSurface = Color(0xFFE6EAF2),
    surfaceContainer = Color(0xFF1F2839), surfaceVariant = Color(0xFF1F2839), onSurfaceVariant = Color(0xFFA7B0C2),
    outline = Color(0xFF3A4459), outlineVariant = Color(0xFF2A3346), error = Color(0xFFFFB4AB),
)

data class ExtraColors(val success: Color, val onSuccess: Color, val successContainer: Color, val warning: Color)
private val LightExtra = ExtraColors(Color(0xFF0A7138), Color.White, Color(0xFFDDF2E5), Color(0xFF8A5100))
private val DarkExtra = ExtraColors(Color(0xFF7FD69B), Color(0xFF00391A), Color(0xFF1B3D2A), Color(0xFFF2B866))
val Extra = staticCompositionLocalOf { LightExtra }

/* Four sizes, two weights, in sp so they follow the phone's font size. Numbers are monospace so they line up. */
object Type {
    val headline = TextStyle(fontSize = 24.sp, fontWeight = FontWeight.SemiBold, lineHeight = 30.sp)
    val title = TextStyle(fontSize = 17.sp, fontWeight = FontWeight.SemiBold, lineHeight = 22.sp)
    val body = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Normal, lineHeight = 21.sp)
    val caption = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Normal, lineHeight = 18.sp)
    val number = TextStyle(fontSize = 24.sp, fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.Monospace, lineHeight = 30.sp)
}

@Composable
fun DrillTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    CompositionLocalProvider(Extra provides if (dark) DarkExtra else LightExtra) {
        MaterialTheme(colorScheme = if (dark) Dark else Light, content = content)
    }
}

val muted: Color @Composable get() = MaterialTheme.colorScheme.onSurfaceVariant

/** Shows a short confirmation in a snackbar. */
val LocalToast = compositionLocalOf<(String) -> Unit> { {} }

/** A screen's scrolling column; stays above the keyboard. */
@Composable
fun Screen(content: LazyListScope.() -> Unit) {
    CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onBackground) {
        LazyColumn(
            Modifier.imePadding(),
            contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            content = content,
        )
    }
}

@Composable
fun Panel(
    modifier: Modifier = Modifier,
    title: String? = null,
    trailing: (@Composable () -> Unit)? = null,
    container: Color = MaterialTheme.colorScheme.surface,
    content: @Composable () -> Unit,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = container),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (title != null || trailing != null) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(title.orEmpty(), style = Type.title, modifier = Modifier.weight(1f))
                    trailing?.invoke()
                }
            }
            content()
        }
    }
}

/** Status label, e.g. "Next" or "3 waiting". Only for real states. */
@Composable
fun Tag(text: String, fg: Color = MaterialTheme.colorScheme.onPrimaryContainer, bg: Color = MaterialTheme.colorScheme.primaryContainer) {
    Box(Modifier.background(bg, RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 4.dp)) {
        Text(text, style = Type.caption.copy(fontWeight = FontWeight.SemiBold), color = fg)
    }
}

/** A value with its label under it. The value is the emphasis, not the label. */
@Composable
fun Stat(value: String, label: String, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(value, style = Type.number)
        Text(label, style = Type.caption, color = muted)
    }
}

/** "Thu 3 Dec" from an ISO date; the raw text if it isn't one. */
fun shortDate(iso: String): String = runCatching {
    java.time.LocalDate.parse(iso.take(10)).format(java.time.format.DateTimeFormatter.ofPattern("EEE d MMM"))
}.getOrDefault(iso)

fun thousands(v: Double): String = "%,d".format(Math.round(v))

fun kg(v: Double): String = if (v % 1.0 == 0.0) "${v.toInt()}" else "%.2f".format(v).trimEnd('0').trimEnd('.')

fun target(sets: Int, repsMin: Int, repsMax: Int, targetKg: Double): String =
    "$sets × " + (if (repsMin == repsMax) "$repsMin" else "$repsMin–$repsMax") + (if (targetKg > 0) " @ ${kg(targetKg)} kg" else "")

/** A short confirming tick, for a set done or something sent. */
fun View.confirmHaptic() {
    performHapticFeedback(if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.VIRTUAL_KEY)
}

/**
 * Voice to text with the phone's own speech recognizer (no microphone permission needed).
 * Returns the mic button to put in a text field; [onText] gets what was heard.
 */
@Composable
fun rememberMic(prompt: String, onText: (String) -> Unit, onError: (String) -> Unit): @Composable () -> Unit {
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.takeIf { it.isNotBlank() }?.let(onText)
    }
    return {
        IconButton(onClick = {
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_PROMPT, prompt)
            try { launcher.launch(intent) } catch (e: ActivityNotFoundException) { onError("This phone has no speech-to-text. Install the Google app, or type instead.") }
        }) { Icon(Icons.Filled.Mic, contentDescription = "Speak instead of typing", tint = MaterialTheme.colorScheme.primary) }
    }
}

fun appendText(current: String, heard: String) = if (current.isBlank()) heard else "${current.trimEnd()} $heard"
