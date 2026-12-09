package org.marlinski.draunch

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Choose the app for one dock slot, or leave it empty. */
@Composable
fun DockPicker(l: Launcher) {
    val slot = l.editingDock ?: return
    BackHandler { l.editingDock = null }
    val current = l.dock.getOrNull(slot)
    Column(
        Modifier
            .fillMaxSize()
            .background(Color(0xF205060A))
            .clickable(enabled = false) {}
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Row(Modifier.fillMaxWidth().padding(start = 26.dp, end = 16.dp, top = 28.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(tr("Dock slot ${slot + 1}", "Emplacement ${slot + 1} du dock"), style = text(28.sp, FontWeight.Light), modifier = Modifier.weight(1f))
            if (current != null) {
                Text(
                    tr("Empty it", "Vider"),
                    style = text(15.sp, FontWeight.Medium, Ink.Soft).copy(shadow = null),
                    modifier = Modifier
                        .clip(CircleShape)
                        .border(1.dp, Ink.GlassEdge, CircleShape)
                        .clickable { l.setDock(slot, null) }
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                )
            }
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
            items(l.apps.list, key = { it.id }) { app ->
                val ic = l.apps.icon(app)
                val chosen = app.id == current?.id
                Row(
                    Modifier
                        .fillMaxWidth()
                        .height(60.dp)
                        .clickable { l.setDock(slot, app) }
                        .padding(start = 26.dp, end = 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val box = Modifier.size(40.dp).clip(CircleShape)
                    if (ic.themed) Box(box.background(Color(0xFF1B1E26)), contentAlignment = Alignment.Center) { Image(ic.bitmap, null, Modifier.size(22.dp)) }
                    else Image(ic.bitmap, null, box)
                    Spacer(Modifier.width(18.dp))
                    Text(app.label, style = text(20.sp, FontWeight.Light), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    if (chosen) Text("✓", style = text(18.sp, FontWeight.Medium, LocalAccent.current))
                }
            }
        }
    }
}
