package com.visteon.connect.navigation.search

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SearchOff
import androidx.compose.material.icons.filled.TravelExplore
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.visteon.connect.core.format.Formatters
import com.visteon.connect.core.theme.VcColors
import com.visteon.connect.core.ui.EmptyState
import com.visteon.connect.core.ui.GhostButton
import com.visteon.connect.core.ui.SectionLabel
import com.visteon.connect.domain.geo.Geo
import com.visteon.connect.domain.model.DistanceUnit
import com.visteon.connect.domain.model.GeoPoint
import com.visteon.connect.domain.model.Place

@Composable
fun SearchScreen(viewModel: SearchViewModel, onBack: () -> Unit, onPlaceChosen: () -> Unit) {
    val query by viewModel.query.collectAsStateWithLifecycle()
    val provider by viewModel.providerHost.collectAsStateWithLifecycle()
    val results by viewModel.results.collectAsStateWithLifecycle()
    val recents by viewModel.recents.collectAsStateWithLifecycle()
    val here by viewModel.here.collectAsStateWithLifecycle()
    val units by viewModel.units.collectAsStateWithLifecycle()
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }

    val choose: (Place) -> Unit = { place ->
        keyboard?.hide()
        viewModel.onPlaceChosen(place)
        onPlaceChosen()
    }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier
                .widthIn(max = 840.dp)
                .fillMaxSize()
                .statusBarsPadding()
                .imePadding(),
        ) {
            Row(Modifier.padding(start = 4.dp, end = 16.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = VcColors.TextPrimary)
                }
                OutlinedTextField(
                    value = query,
                    onValueChange = viewModel::onQueryChange,
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(focus),
                    placeholder = { Text("Where to?") },
                    leadingIcon = { Icon(Icons.Filled.Search, null, tint = VcColors.Gold) },
                    trailingIcon = {
                        if (query.isNotEmpty()) {
                            IconButton(onClick = { viewModel.onQueryChange("") }) {
                                Icon(Icons.Filled.Clear, contentDescription = "Clear")
                            }
                        }
                    },
                    singleLine = true,
                    shape = CircleShape,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = {
                        (results as? SearchResults.Found)?.places?.firstOrNull()?.let(choose) ?: keyboard?.hide()
                    }),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = VcColors.Gold,
                        unfocusedBorderColor = VcColors.Outline,
                        cursorColor = VcColors.Gold,
                        focusedContainerColor = VcColors.Charcoal,
                        unfocusedContainerColor = VcColors.Charcoal,
                    ),
                )
            }
            Box(Modifier.fillMaxWidth().height(3.dp).padding(horizontal = 24.dp)) {
                if (results is SearchResults.Loading) {
                    LinearProgressIndicator(Modifier.fillMaxWidth(), color = VcColors.Gold, trackColor = VcColors.OutlineSoft)
                }
            }
            if (provider.isNotEmpty()) {
                Text(
                    "Results from $provider · © OpenStreetMap contributors",
                    style = MaterialTheme.typography.bodySmall,
                    color = VcColors.TextMuted,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 6.dp),
                )
            }

            when (val r = results) {
                SearchResults.Loading -> Unit
                SearchResults.Idle -> {
                    if (recents.isEmpty()) {
                        CenteredState(Icons.Filled.TravelExplore, "Search for a destination", "Type an address, a place or a point of interest.")
                    } else {
                        PlaceList(
                            header = { RecentsHeader(onClear = viewModel::clearRecents) },
                            places = recents,
                            icon = Icons.Filled.History,
                            here = here?.point,
                            units = units,
                            onClick = choose,
                        )
                    }
                }
                is SearchResults.Found -> if (r.places.isEmpty()) {
                    CenteredState(Icons.Filled.SearchOff, "No results", "Try a different spelling or add a city name.")
                } else {
                    PlaceList(header = null, places = r.places, icon = Icons.Filled.Place, here = here?.point, units = units, onClick = choose)
                }
                is SearchResults.Failed -> CenteredState(Icons.Filled.CloudOff, "Search unavailable", r.message) {
                    GhostButton("Try again", onClick = viewModel::retry)
                }
            }
        }
    }
}

@Composable
private fun RecentsHeader(onClear: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        SectionLabel("Recent", Modifier.weight(1f))
        TextButton(onClick = onClear) { Text("Clear", color = VcColors.TextSecondary) }
    }
}

@Composable
private fun PlaceList(
    header: (@Composable () -> Unit)?,
    places: List<Place>,
    icon: ImageVector,
    here: GeoPoint?,
    units: DistanceUnit,
    onClick: (Place) -> Unit,
) {
    LazyColumn(Modifier.fillMaxSize()) {
        if (header != null) item { header() }
        items(places, key = { it.id }) { place ->
            PlaceRow(place, icon, here?.let { Geo.distanceM(it, place.point) }, units) { onClick(place) }
            HorizontalDivider(Modifier.padding(start = 76.dp, end = 16.dp), color = VcColors.OutlineSoft)
        }
    }
}

@Composable
private fun PlaceRow(place: Place, icon: ImageVector, distanceM: Double?, units: DistanceUnit, onClick: () -> Unit) {
    Surface(onClick = onClick, color = androidx.compose.ui.graphics.Color.Transparent) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(40.dp)
                    .background(VcColors.CharcoalHigh, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, tint = VcColors.Gold, modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(place.name, style = MaterialTheme.typography.titleMedium, color = VcColors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val sub = listOfNotNull(place.category?.replaceFirstChar { it.uppercase() }, place.address.ifBlank { null }).joinToString(" · ")
                if (sub.isNotEmpty()) {
                    Text(sub, style = MaterialTheme.typography.bodySmall, color = VcColors.TextSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            if (distanceM != null) {
                Spacer(Modifier.width(12.dp))
                Text(Formatters.distance(distanceM, units).toString(), style = MaterialTheme.typography.labelMedium, color = VcColors.Gold)
            }
        }
    }
}

@Composable
private fun CenteredState(icon: ImageVector, title: String, message: String, action: (@Composable () -> Unit)? = null) {
    Box(Modifier.fillMaxWidth().padding(top = 32.dp), contentAlignment = Alignment.TopCenter) {
        EmptyState(icon = icon, title = title, message = message, action = action)
    }
}
