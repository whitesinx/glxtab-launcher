package com.afdalah.headunit.ui.dashboard

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.afdalah.headunit.R
import com.afdalah.headunit.app
import com.afdalah.headunit.nav.InCardNavigation.Place
import com.afdalah.headunit.nav.PlaceHistory
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.afdalah.headunit.ui.components.HuIcon
import com.afdalah.headunit.ui.components.HuText
import com.afdalah.headunit.ui.components.huClickable
import com.afdalah.headunit.ui.theme.HuDimens
import com.afdalah.headunit.ui.theme.HuShapes
import com.afdalah.headunit.ui.theme.HuTheme
import kotlinx.coroutines.launch

/** Parked-only search over the map card: type a place or address, pick a result to navigate there. */
@Composable
fun PlaceSearch(busy: Boolean, onPick: (Place) -> Unit, onClose: () -> Unit) {
    val app = LocalContext.current.app
    val c = HuTheme.colors
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Place>?>(null) }
    var searching by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val history by app.placeHistory.entries.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { focus.requestFocus() }
    val run: () -> Unit = {
        if (query.isNotBlank() && !searching) {
            searching = true
            scope.launch { results = app.inCardNav.search(query.trim()); searching = false }
        }
    }

    Column(
        Modifier.fillMaxSize().background(c.background).padding(20.dp), // Opaque: nothing of the map shows through.
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            BasicTextField(
                value = query,
                onValueChange = { query = it },
                singleLine = true,
                textStyle = HuTheme.type.headline.copy(color = c.labelPrimary),
                cursorBrush = SolidColor(c.accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { run() }),
                decorationBox = { field ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (query.isEmpty()) HuText("Search a place", HuTheme.type.headline, color = c.labelSecondary, maxLines = 1)
                        field()
                    }
                },
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = HuDimens.minTarget)
                    .clip(HuShapes.button)
                    .background(c.fill)
                    .focusRequester(focus)
                    .semantics { contentDescription = "Search for a place or address" }
                    .padding(horizontal = 20.dp, vertical = 24.dp),
            )
            MapChip(R.drawable.ic_x, "Close", onClick = onClose)
        }
        val r = results
        when {
            busy -> HuText("Finding route…", HuTheme.type.body, color = c.labelSecondary)
            searching -> HuText("Searching…", HuTheme.type.body, color = c.labelSecondary)
            r == null && history.isNotEmpty() -> TopPlaces(history.take(5), onPick, onRemove = app.placeHistory::remove, onClear = app.placeHistory::clear)
            r == null -> HuText("Type a place or address, then Search", HuTheme.type.body, color = c.labelSecondary)
            r.isEmpty() -> HuText("Nothing found. Try adding the area, e.g. \"Grand Indonesia, Jakarta\"", HuTheme.type.body, color = c.labelSecondary)
            else -> r!!.forEach { place ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = HuDimens.minTarget)
                        .clip(HuShapes.button)
                        .background(c.fill)
                        .huClickable(label = "Navigate to ${place.title}") { onPick(place) }
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    HuIcon(R.drawable.ic_map_pin, null, size = HuDimens.iconSmall, tint = c.labelSecondary)
                    Column(Modifier.weight(1f)) {
                        HuText(place.title, HuTheme.type.headline, maxLines = 1)
                        if (place.subtitle != place.title) HuText(place.subtitle, HuTheme.type.callout, color = c.labelSecondary, maxLines = 1)
                    }
                }
            }
        }
    }
}

/** Most used destinations: tap to go, X to forget one, Clear to forget all. */
@Composable
private fun TopPlaces(top: List<PlaceHistory.Entry>, onPick: (Place) -> Unit, onRemove: (PlaceHistory.Entry) -> Unit, onClear: () -> Unit) {
    val c = HuTheme.colors
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        HuText("Top places", HuTheme.type.headline, color = c.labelSecondary, modifier = Modifier.weight(1f))
        // Forgets every place: a quiet text button, apart from Close.
        HuText(
            "Clear all", HuTheme.type.callout, color = c.labelSecondary, maxLines = 1,
            modifier = Modifier.clip(HuShapes.button).huClickable(label = "Clear all top places", onClick = onClear)
                .padding(horizontal = 16.dp, vertical = 16.dp),
        )
    }
    top.forEach { e ->
        Row(
            Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = HuDimens.minTarget)
                .clip(HuShapes.button)
                .background(c.fill)
                .huClickable(label = "Navigate to ${e.title}") { onPick(Place(e.title, e.subtitle, e.lat, e.lng)) }
                .padding(start = 20.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            HuIcon(R.drawable.ic_history, null, size = HuDimens.iconSmall, tint = c.labelSecondary)
            Column(Modifier.weight(1f)) {
                HuText(e.title, HuTheme.type.headline, maxLines = 1)
                if (e.subtitle != e.title) HuText(e.subtitle, HuTheme.type.callout, color = c.labelSecondary, maxLines = 1)
            }
            Box(
                Modifier.size(HuDimens.minTarget).clip(HuShapes.pill).huClickable(label = "Remove ${e.title} from history") { onRemove(e) },
                contentAlignment = Alignment.Center,
            ) { HuIcon(R.drawable.ic_x, null, size = HuDimens.iconSmall, tint = c.labelSecondary) }
        }
    }
}
