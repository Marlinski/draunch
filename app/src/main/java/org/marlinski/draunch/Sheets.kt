package org.marlinski.draunch

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import android.view.HapticFeedbackConstants
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** An app's icon in a circle, black and white, with a small padlock for the private space's apps. */
@Composable
fun AppIcon(l: Launcher, app: AppEntry?, size: Dp, modifier: Modifier = Modifier) {
    val box = Modifier.size(size).clip(CircleShape)
    if (app == null) {
        Box(modifier.then(box).border(1.dp, Ink.Mute.copy(alpha = .5f), CircleShape), contentAlignment = Alignment.Center) {
            Text("+", style = text((size.value * .4f).sp, FontWeight.Light, Ink.Mute).copy(shadow = null))
        }
        return
    }
    val ic = l.apps.icon(app)
    Box(modifier.size(size)) {
        if (ic.themed) Box(box.background(Color(0xFF1B1E26)), contentAlignment = Alignment.Center) { Image(ic.bitmap, app.label, Modifier.size(size * .55f)) }
        else Image(ic.bitmap, app.label, box)
        if (app.private) Padlock(Modifier.align(Alignment.BottomEnd).offset(x = size * .08f, y = size * .08f).size(size * .42f))
    }
}

/** A small padlock in a dark disc: this app is in the private space. */
@Composable
fun Padlock(modifier: Modifier = Modifier) {
    Canvas(modifier.clip(CircleShape).background(Color(0xFF0B0C10)).border(1.dp, Ink.GlassEdge, CircleShape)) {
        val u = size.minDimension
        val bodyW = u * .44f
        val bodyH = u * .32f
        val left = (u - bodyW) / 2
        val top = u * .46f
        val stroke = u * .075f
        // the shackle: a narrow arch above the body
        val sw = bodyW * .62f
        drawArc(
            Ink.Main, 180f, 180f, false,
            topLeft = Offset((u - sw) / 2, top - sw * .78f),
            size = Size(sw, sw * 1.1f),
            style = Stroke(stroke, cap = StrokeCap.Round),
        )
        drawLine(Ink.Main, Offset((u - sw) / 2, top - sw * .78f + sw * .55f), Offset((u - sw) / 2, top), stroke)
        drawLine(Ink.Main, Offset((u + sw) / 2, top - sw * .78f + sw * .55f), Offset((u + sw) / 2, top), stroke)
        drawRoundRect(Ink.Main, Offset(left, top), Size(bodyW, bodyH), CornerRadius(u * .06f))
    }
}

/** Choose the app for a dock or wheel slot, or leave it empty. */
@Composable
fun AppPicker(l: Launcher) {
    val ref = l.picking ?: return
    BackHandler { l.picking = null }
    val current = (if (ref.wheel) l.wheel else l.dock).getOrNull(ref.index)
    val title = if (ref.wheel) tr("Wheel, slot ${ref.index + 1}", "Roue, emplacement ${ref.index + 1}")
    else tr("Dock, slot ${ref.index + 1}", "Dock, emplacement ${ref.index + 1}")
    Column(
        Modifier
            .fillMaxSize()
            .background(Color(0xF805060A))
            .clickable(remember { MutableInteractionSource() }, null) {}
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Row(Modifier.fillMaxWidth().padding(start = 26.dp, end = 16.dp, top = 28.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = text(28.sp, FontWeight.Light), modifier = Modifier.weight(1f))
            if (current != null) Pill(tr("Empty it", "Vider")) { l.setSlot(ref, null) }
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
            items(l.apps.list, key = { it.id }) { app ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .height(60.dp)
                        .clickable { l.setSlot(ref, app) }
                        .padding(start = 26.dp, end = 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AppIcon(l, app, 40.dp)
                    Spacer(Modifier.width(18.dp))
                    Text(app.label, style = text(20.sp, FontWeight.Light), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    if (app.id == current?.id) Text("✓", style = text(18.sp, FontWeight.Medium, LocalAccent.current))
                }
            }
        }
    }
}

@Composable
private fun Pill(label: String, selected: Boolean = false, onClick: () -> Unit) {
    val accent = LocalAccent.current
    Text(
        label,
        style = text(15.sp, FontWeight.Medium, if (selected) Color(0xFF101114) else Ink.Soft).copy(shadow = null),
        modifier = Modifier
            .clip(CircleShape)
            .background(if (selected) accent else Color.Transparent)
            .border(1.dp, if (selected) accent else Ink.GlassEdge, CircleShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 9.dp),
    )
}

/** Long-press on an app: open it, its info, uninstall, or put it in the dock or on the wheel. */
@Composable
fun AppMenu(l: Launcher) {
    val app = l.menuApp
    val view = LocalView.current
    AnimatedVisibility(app != null, enter = fadeIn(tween(140)), exit = fadeOut(tween(140))) {
        val a = app ?: return@AnimatedVisibility
        BackHandler { l.menuApp = null }
        var placing by remember(a) { mutableStateOf<Boolean?>(null) } // true: wheel, false: dock
        Box(
            Modifier
                .fillMaxSize()
                .background(Color(0xB305060A))
                .clickable(remember { MutableInteractionSource() }, null) { l.menuApp = null },
            contentAlignment = Alignment.BottomCenter,
        ) {
            val shape = RoundedCornerShape(28.dp)
            Column(
                Modifier
                    .navigationBarsPadding()
                    .padding(14.dp)
                    .fillMaxWidth()
                    .clip(shape)
                    .background(Color(0xF2121419))
                    .border(1.dp, Ink.GlassEdge, shape)
                    .clickable(remember { MutableInteractionSource() }, null) {}
                    .padding(vertical = 14.dp),
            ) {
                Row(Modifier.padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    AppIcon(l, a, 48.dp)
                    Spacer(Modifier.width(16.dp))
                    Text(a.label, style = text(22.sp, FontWeight.Light), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.height(6.dp))
                when (placing) {
                    null -> {
                        MenuRow(tr("Open", "Ouvrir")) { l.menuApp = null; l.apps.launch(a, view, null) }
                        MenuRow(tr("Put in the dock", "Mettre dans le dock")) { placing = false }
                        MenuRow(tr("Put on the wheel", "Mettre sur la roue")) { placing = true }
                        MenuRow(tr("App info", "Infos sur l'appli")) { l.menuApp = null; l.appInfo(a) }
                        if (a.private && !l.apps.privateLocked) MenuRow(tr("Lock the private space", "Verrouiller l'espace privé")) { l.menuApp = null; l.apps.lockPrivate() }
                        MenuRow(tr("Uninstall", "Désinstaller"), Ink.Bad) { l.menuApp = null; l.uninstall(a) }
                    }
                    else -> {
                        val wheel = placing == true
                        Text(
                            tr("Replace which slot?", "Remplacer quel emplacement ?"),
                            style = text(15.sp, color = Ink.Mute).copy(shadow = null),
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                        )
                        SlotRow(l, if (wheel) l.wheel else l.dock) { i ->
                            view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                            l.setSlot(SlotRef(wheel, i), a)
                            l.menuApp = null
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MenuRow(label: String, color: Color = Ink.Main, onClick: () -> Unit) {
    Text(
        label,
        style = text(18.sp, FontWeight.Normal, color).copy(shadow = null),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 14.dp),
    )
}

/** The slots of the dock or the wheel as a row of icons; tap one. */
@Composable
private fun SlotRow(l: Launcher, slots: List<AppEntry?>, onSlot: (Int) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        slots.forEachIndexed { i, app ->
            AppIcon(l, app, if (slots.size > 5) 42.dp else 52.dp, Modifier.clickable { onSlot(i) })
        }
    }
}

/** Draunch's settings: background, wheel, dock, permissions, handwriting, about. */
@Composable
fun SettingsScreen(l: Launcher) {
    AnimatedVisibility(
        l.settingsOpen,
        enter = fadeIn(tween(160)) + slideInVertically(spring(dampingRatio = .9f, stiffness = 500f)) { it / 12 },
        exit = fadeOut(tween(140)) + slideOutVertically(tween(160)) { it / 16 },
    ) {
        BackHandler { l.settingsOpen = false }
        val listening = l.notificationsAllowed
        val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri -> uri?.let(l::exportHandwriting) }
        var confirmForget by remember { mutableStateOf(false) }
        val pickPhoto = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> uri?.let(l::usePhoto) }
        Column(
            Modifier
                .fillMaxSize()
                .background(Color(0xF805060A))
                .clickable(remember { MutableInteractionSource() }, null) {}
                .statusBarsPadding()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 26.dp, vertical = 28.dp),
        ) {
            Text(tr("Settings", "Réglages"), style = text(40.sp, FontWeight.ExtraLight))
            Section(tr("Background", "Fond"))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Pill(tr("Mountains", "Montagnes"), l.backgroundMode == BackgroundMode.Mountains) { l.setBackground(BackgroundMode.Mountains) }
                Pill(tr("Wallpaper", "Fond d'écran"), l.backgroundMode == BackgroundMode.Wallpaper) { l.setBackground(BackgroundMode.Wallpaper) }
                Pill(tr("Photo…", "Photo…"), l.backgroundMode == BackgroundMode.Photo) {
                    pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                }
            }
            Section(tr("Wheel", "Roue"), tr("Hold anywhere on the home. Tap a slot to change it.", "Maintiens n'importe où. Touche un emplacement pour le changer."))
            SlotRow(l, l.wheel) { i -> l.picking = SlotRef(true, i) }
            Section(tr("Dock", "Dock"), tr("Also: long-press a dock icon.", "Aussi : appui long sur une icône du dock."))
            SlotRow(l, l.dock) { i -> l.picking = SlotRef(false, i) }
            if (l.apps.privateSpace != null) {
                Section(tr("Private space", "Espace privé"), tr("Its apps are in the list with a padlock. Opening one unlocks it.", "Ses applis sont dans la liste avec un cadenas. En ouvrir une le déverrouille."))
                SettingRow(tr("Install apps in the private space", "Installer des applis dans l'espace privé"), tr("Opens the app store inside it", "Ouvre la boutique d'applis à l'intérieur")) {
                    l.installInPrivate()
                }
                SettingRow(
                    if (l.apps.privateLocked) tr("Unlock", "Déverrouiller") else tr("Lock", "Verrouiller"),
                    if (l.apps.privateLocked) tr("Locked", "Verrouillé") else tr("Unlocked", "Déverrouillé"),
                ) { if (l.apps.privateLocked) l.apps.unlockPrivate() else l.apps.lockPrivate() }
            }
            Section(tr("Permissions", "Autorisations"))
            SettingRow(tr("Notification access", "Accès aux notifications"), if (listening) tr("On: player and unread count", "Activé : lecteur et non-lus") else tr("Off: tap to allow", "Désactivé : touche pour autoriser")) { l.notificationAccess() }
            SettingRow(
                tr("Files in the search", "Fichiers dans la recherche"),
                if (l.filesAllowed) tr("On: ${l.fileCount} files, from 2 letters", "Activé : ${l.fileCount} fichiers, dès 2 lettres") else tr("Off: tap to allow all files access", "Désactivé : touche pour autoriser l'accès aux fichiers"),
            ) { l.filesAccess() }
            SettingRow(tr("Default home app", "Appli d'accueil par défaut"), tr("Make Draunch your home", "Faire de Draunch ton accueil")) { l.homeSettings() }
            SettingRow(tr("Contacts and calendar", "Contacts et agenda"), tr("For search and your next event", "Pour la recherche et ton prochain rendez-vous")) {
                l.apps.byPackage("org.marlinski.draunch")?.let(l::appInfo) ?: l.toast(tr("Open Draunch's app info", "Ouvre les infos de Draunch"))
            }
            Section(tr("Handwriting", "Écriture"))
            SettingRow(tr("Teach my handwriting", "Apprendre mon écriture"), tr("Each letter, capital and small: about two minutes", "Chaque lettre, majuscule et minuscule : environ deux minutes")) {
                l.teaching = true
            }
            SettingRow(tr("Export my drawings", "Exporter mes dessins"), tr("The letters from the teach page, as a file", "Les lettres de la page d'apprentissage, dans un fichier")) {
                export.launch("draunch-handwriting.json")
            }
            SettingRow(
                if (confirmForget) tr("Tap again to forget", "Touche encore pour oublier") else tr("Forget my handwriting", "Oublier mon écriture"),
                tr("Draunch goes back to its built-in letter shapes", "Draunch revient à ses formes de lettres de base"),
                if (confirmForget) Ink.Bad else Ink.Main,
            ) {
                if (confirmForget) {
                    l.forgetHandwriting()
                    l.toast(tr("Handwriting forgotten", "Écriture oubliée"))
                    confirmForget = false
                } else confirmForget = true
            }
            Section(tr("About", "À propos"))
            SettingRow("Draunch ${l.version}", "github.com/Marlinski/draunch") { l.openUrl("https://github.com/Marlinski/draunch") }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun Section(title: String, hint: String? = null) {
    Spacer(Modifier.height(30.dp))
    Text(title, style = text(15.sp, FontWeight.SemiBold, Ink.Mute).copy(shadow = null))
    if (hint != null) Text(hint, style = text(14.sp, color = Ink.Mute).copy(shadow = null))
    Spacer(Modifier.height(12.dp))
}

@Composable
private fun SettingRow(title: String, subtitle: String, color: Color = Ink.Main, onClick: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp),
    ) {
        Text(title, style = text(18.sp, FontWeight.Normal, color).copy(shadow = null))
        Text(subtitle, style = text(14.sp, color = Ink.Mute).copy(shadow = null))
    }
}
