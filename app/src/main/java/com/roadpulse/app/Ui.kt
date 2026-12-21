package com.roadpulse.app

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

// ---------------------------------------------------------------- basics
@Composable
fun Ic(@DrawableRes id: Int, tint: Color, size: Dp = 24.dp, modifier: Modifier = Modifier) {
    Icon(painterResource(id), contentDescription = null, tint = tint, modifier = modifier.size(size))
}

@Composable
fun Txt(text: String, style: TextStyle, color: Color = rp.onSurface, modifier: Modifier = Modifier,
        maxLines: Int = Int.MAX_VALUE, align: TextAlign? = null) {
    Text(text, style = style, color = color, modifier = modifier, maxLines = maxLines,
        overflow = if (maxLines == Int.MAX_VALUE) TextOverflow.Clip else TextOverflow.Ellipsis, textAlign = align)
}

@Composable
fun Logo(size: Dp = 48.dp) {
    Image(painterResource(if (rp.dark) R.drawable.logo_mark_dark else R.drawable.logo_mark), contentDescription = "RoadPulse", modifier = Modifier.size(size))
}

@Composable
fun Card1(modifier: Modifier = Modifier, container: Color = rp.surfaceLowest, border: Color? = rp.outlineVariant, shape: Shape = RpShape.xl,
          onClick: (() -> Unit)? = null, padding: Dp = 16.dp, content: @Composable () -> Unit) {
    var m = modifier.clip(shape).background(container)
    if (border != null) m = m.border(1.dp, border, shape)
    if (onClick != null) m = m.clickable(onClick = onClick)
    Box(m.padding(padding)) { content() }
}

/** Small uppercase-ish status tag (GPS LOCK, MP4 ...) or sentence-case chip with an optional icon. */
@Composable
fun Tag(text: String, bg: Color, fg: Color, @DrawableRes icon: Int? = null, modifier: Modifier = Modifier) {
    Row(modifier.clip(RpShape.default).background(bg).padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) { Ic(icon, fg, 14.dp); Spacer(Modifier.width(4.dp)) }
        Txt(text, RpT.labelSm, fg)
    }
}

@Composable
fun Bar(progress: Float, color: Color, modifier: Modifier = Modifier, height: Dp = 4.dp) {
    Box(modifier.fillMaxWidth().height(height).clip(RpShape.full).background(rp.surfaceHighest)) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(progress.coerceIn(0f, 1f)).clip(RpShape.full).background(color))
    }
}

// ---------------------------------------------------------------- buttons
@Composable
fun PillButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, @DrawableRes icon: Int? = null,
               container: Color = rp.primary, content: Color = rp.onPrimary, enabled: Boolean = true, busy: Boolean = false,
               height: Dp = 48.dp) {
    val fill = if (enabled || busy) container else rp.surfaceHighest
    val ink = if (enabled || busy) content else rp.onSurfaceVariant
    Row(
        modifier.heightIn(min = maxOf(height, 48.dp)).clip(RpShape.full).background(fill)
            .clickable(enabled = enabled && !busy, role = Role.Button, onClick = onClick).padding(horizontal = 18.dp),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
    ) {
        if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = ink)
        else if (icon != null) Ic(icon, ink, 20.dp)
        if (busy || icon != null) Spacer(Modifier.width(8.dp))
        Txt(text, RpT.labelLg, ink)
    }
}

@Composable
fun OutlinePill(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, @DrawableRes icon: Int? = null,
                color: Color = rp.primary, enabled: Boolean = true, height: Dp = 40.dp) {
    Row(
        modifier.heightIn(min = maxOf(height, 48.dp)).clip(RpShape.full).border(1.dp, if (enabled) rp.outline else rp.outlineVariant, RpShape.full)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
    ) {
        val ink = if (enabled) color else rp.onSurfaceVariant
        if (icon != null) { Ic(icon, ink, 18.dp); Spacer(Modifier.width(8.dp)) }
        Txt(text, RpT.labelLg, ink)
    }
}

@Composable
fun TextAction(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, @DrawableRes icon: Int? = null, color: Color = rp.secondary) {
    Row(modifier.heightIn(min = 40.dp).clip(RpShape.full).clickable(onClick = onClick).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) { Ic(icon, color, 18.dp); Spacer(Modifier.width(6.dp)) }
        Txt(text, RpT.labelLg, color)
    }
}

@Composable
fun Chip(text: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, @DrawableRes icon: Int? = null, enabled: Boolean = true) {
    val bg = if (selected) rp.secondaryContainer else Color.Transparent
    val fg = if (selected) rp.onSecondaryContainer else rp.onSurfaceVariant
    Row(
        modifier.height(32.dp).clip(RpShape.default).background(bg).alpha(if (enabled) 1f else 0.5f)
            .then(if (selected) Modifier else Modifier.border(1.dp, rp.outline, RpShape.default))
            .clickable(enabled = enabled, onClick = onClick).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) { Ic(icon, fg, 18.dp); Spacer(Modifier.width(6.dp)) }
        Txt(text, RpT.labelLg, fg)
    }
}

@Composable
fun ChipRow(content: @Composable RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp), content = content)
}

@Composable
fun SwitchRow(title: String, sub: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(checked, role = Role.Switch, onValueChange = onChange).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Txt(title, RpT.bodyMd)
            if (sub != null) Txt(sub, RpT.bodySm, rp.onSurfaceVariant)
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked, null)
    }
}

@Composable
fun CheckRow(text: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
        .toggleable(checked, enabled = enabled, role = Role.Checkbox, onValueChange = onChange), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked, null, Modifier.size(48.dp), enabled = enabled)
        Txt(text, RpT.bodyMd)
    }
}

@Composable
fun Field(label: String, value: String, onChange: (String) -> Unit, @DrawableRes leading: Int? = null, password: Boolean = false,
          trailing: (@Composable () -> Unit)? = null, mono: Boolean = false, modifier: Modifier = Modifier, error: Boolean = false,
          enabled: Boolean = true) {
    OutlinedTextField(
        value = value, onValueChange = onChange, singleLine = true, isError = error, enabled = enabled,
        keyboardOptions = if (password) androidx.compose.foundation.text.KeyboardOptions(
            keyboardType = androidx.compose.ui.text.input.KeyboardType.Password
        ) else androidx.compose.foundation.text.KeyboardOptions.Default,
        label = { Txt(label, RpT.labelMd, rp.onSurfaceVariant) },
        leadingIcon = if (leading != null) ({ Ic(leading, rp.onSurfaceVariant, 20.dp) }) else null,
        trailingIcon = trailing,
        visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
        textStyle = if (mono) RpT.monoSm.copy(color = rp.onSurface) else RpT.bodyLg.copy(color = rp.onSurface),
        shape = RpShape.sm,
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = rp.secondary, unfocusedBorderColor = rp.outline, errorBorderColor = rp.error,
            focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent, cursorColor = rp.secondary),
        modifier = modifier.fillMaxWidth().heightIn(min = 56.dp),
    )
}

@Composable
fun Banner(text: String, bg: Color, fg: Color, @DrawableRes icon: Int, title: String? = null, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().clip(RpShape.md).background(bg).padding(12.dp), verticalAlignment = Alignment.Top) {
        Ic(icon, fg, 20.dp); Spacer(Modifier.width(12.dp))
        Column {
            if (title != null) Txt(title, RpT.titleSm, fg)
            Txt(text, RpT.bodySm, fg)
        }
    }
}

@Composable
fun Section(title: String, modifier: Modifier = Modifier, trailing: (@Composable () -> Unit)? = null) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Txt(title, RpT.titleMd, modifier = Modifier.weight(1f))
        trailing?.invoke()
    }
}

@Composable
fun PulseDot(color: Color, size: Dp = 10.dp) {
    val a = rememberInfiniteTransition(label = "rec").animateFloat(
        initialValue = 0.3f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(700, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "recAlpha")
    Box(Modifier.size(size).alpha(a.value).clip(CircleShape).background(color))
}

@Composable
fun EmptyState(@DrawableRes icon: Int, title: String, body: String, modifier: Modifier = Modifier, actions: @Composable () -> Unit = {}) {
    Column(modifier.fillMaxWidth().padding(vertical = 40.dp, horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Ic(icon, rp.outline, 56.dp)
        Spacer(Modifier.height(16.dp))
        Txt(title, RpT.headlineSm, align = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Txt(body, RpT.bodyMd, rp.onSurfaceVariant, align = TextAlign.Center)
        Spacer(Modifier.height(24.dp))
        actions()
    }
}

// ---------------------------------------------------------------- app chrome
@Composable
fun TopBar(title: String, serverOk: Boolean?, onBell: () -> Unit, onBack: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().statusBarsPadding().heightIn(min = 64.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) {
            Box(Modifier.size(48.dp).clip(CircleShape).semantics { contentDescription = "Back" }.clickable(onClick = onBack), contentAlignment = Alignment.Center) { Ic(R.drawable.ic_arrow_back, rp.onSurface) }
        }
        Txt(title, RpT.headlineSm, modifier = Modifier.weight(1f), maxLines = 1)
        val ok = serverOk
        Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
            when (ok) {
                true -> Ic(R.drawable.ic_cloud_done, rp.secondary)
                false -> Ic(R.drawable.ic_error, rp.warning)
                null -> CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = rp.outline)
            }
        }
        Box(Modifier.size(48.dp).clip(CircleShape).semantics { contentDescription = "Notification settings" }.clickable(onClick = onBell), contentAlignment = Alignment.Center) { Ic(R.drawable.ic_notifications, rp.onSurfaceVariant) }
    }
}

/** 80 dp bar, three destinations, 64x32 pill under the active one. Locked while a trip is being recorded. */
@Composable
fun BottomBar(selected: Int, locked: Boolean, onSelect: (Int) -> Unit) {
    val items = listOf(Triple("Record", R.drawable.ic_videocam, 0), Triple("Upload", R.drawable.ic_cloud_upload, 1), Triple("Trips", R.drawable.ic_route, 2))
    Column(Modifier.fillMaxWidth().background(rp.surfaceContainer).navigationBarsPadding()) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(rp.outlineVariant))
        Row(Modifier.fillMaxWidth().height(80.dp), verticalAlignment = Alignment.CenterVertically) {
            items.forEach { (label, icon, idx) ->
                val sel = selected == idx
                val enabled = !locked
                Column(
                    Modifier.weight(1f).fillMaxHeight().alpha(if (locked && !sel) 0.38f else 1f).clickable(enabled = enabled) { onSelect(idx) },
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
                ) {
                    Box(Modifier.width(64.dp).height(32.dp).clip(RpShape.full).background(if (sel) rp.secondaryContainer else Color.Transparent), contentAlignment = Alignment.Center) {
                        Ic(if (locked && idx == 0) R.drawable.ic_lock else icon, if (sel) rp.onSecondaryContainer else rp.onSurfaceVariant)
                    }
                    Spacer(Modifier.height(4.dp))
                    Txt(label, RpT.labelMd, if (sel) rp.onSurface else rp.onSurfaceVariant)
                }
            }
        }
    }
}
