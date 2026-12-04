package app.drillbook.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ShowChart
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.FitnessCenter
import androidx.compose.material.icons.filled.Sports
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

enum class Tab(val label: String, val icon: ImageVector) {
    Today("Today", Icons.Filled.FitnessCenter),
    Plan("Plan", Icons.Filled.CalendarMonth),
    Coach("Coach", Icons.Filled.Sports),
    Progress("Progress", Icons.AutoMirrored.Filled.ShowChart),
    Connect("Connect", Icons.Filled.Sync),
}

/**
 * Anchors a screen can scroll to and highlight when another screen, a snackbar or a notification
 * links to it. A link is a tab plus one of these.
 */
object Focus {
    fun feedback(sessionId: String) = "feedback:$sessionId"
    fun session(sessionId: String) = "session:$sessionId"
    fun review(at: String) = "review:$at"
    fun day(dayId: String) = "day:$dayId"
    const val NEXT = "next"
    const val WEIGH = "weigh"
    const val ASK = "ask"
    const val NOTE = "note"
    const val CHANGES = "changes"
    const val BODY = "body"
    const val RECOVERY = "recovery"
    const val SESSIONS = "sessions"
    const val HEALTH = "health"
    const val WATCH = "watch"
    const val INBODY = "inbody"
    const val MENTOR = "mentor"

    /** "coach/review:2026-12-04T…" as sent by a notification. */
    fun parse(link: String): Pair<Tab, String?>? {
        val tab = Tab.entries.firstOrNull { link.substringBefore('/').equals(it.name, ignoreCase = true) } ?: return null
        return tab to link.substringAfter('/', "").ifBlank { null }
    }
    fun link(tab: Tab, focus: String?) = tab.name.lowercase() + (focus?.let { "/$it" } ?: "")
}

/** Moves between tabs, opens a workout, and shows confirmations with a next step. */
class Nav(
    val go: (Tab, String?) -> Unit,
    val startSession: (dayId: String) -> Unit,
    val toast: (message: String, action: String?, onAction: (() -> Unit)?) -> Unit,
) {
    fun to(tab: Tab, focus: String? = null) = go(tab, focus)
    fun say(message: String) = toast(message, null, null)
    fun say(message: String, action: String, onAction: () -> Unit) = toast(message, action, onAction)
}

val LocalNav = staticCompositionLocalOf { Nav({ _, _ -> }, {}, { _, _, _ -> }) }

/** Collects a screen's items with their keys, so a link can scroll to one by key. */
class ScreenItems {
    internal val list = mutableListOf<Pair<Any, @Composable () -> Unit>>()
    fun item(key: Any? = null, content: @Composable () -> Unit) { list += (key ?: "#${list.size}") to content }
}

/**
 * A screen's scrolling column; stays above the keyboard. When [focus] names one of its item keys,
 * it scrolls there and outlines the item for a moment, then calls [onFocused].
 */
@Composable
fun Screen(focus: String? = null, onFocused: () -> Unit = {}, build: ScreenItems.() -> Unit) {
    val items = ScreenItems().apply(build).list
    val listState = rememberLazyListState()
    var flash by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(focus) {
        if (focus == null) return@LaunchedEffect
        val i = items.indexOfFirst { it.first == focus }
        if (i >= 0) { listState.animateScrollToItem(i); flash = focus }
        onFocused()
        delay(1600)
        flash = null
    }
    CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onBackground) {
        LazyColumn(
            Modifier.imePadding(),
            state = listState,
            contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            items.forEach { (key, content) ->
                item(key = key) {
                    val alpha by animateFloatAsState(if (flash == key) 1f else 0f, tween(400), label = "focus")
                    val color = MaterialTheme.colorScheme.primary.copy(alpha = alpha)
                    androidx.compose.foundation.layout.Box(Modifier.border(2.dp, color, RoundedCornerShape(18.dp))) { content() }
                }
            }
        }
    }
}
