package com.roadpulse.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class AccountEditor(val account: Api.Account?)

private enum class Change(val title: String, val command: String = "") {
    Create("Create account"), Manage("Manage account"),
    Promote("Make admin", "promote"), Demote("Remove admin access", "demote"),
    Enable("Enable account", "enable"), Disable("Disable account", "disable"),
    Reset("Reset password", "reset_password"), Delete("Delete account")
}

@Composable
internal fun AccountDialog(edit: AccountEditor, dismiss: () -> Unit, saved: (String) -> Unit) {
    val user = edit.account
    val self = user?.username == Session.username
    val token = Session.token
    val scope = rememberCoroutineScope()
    var action by remember { mutableStateOf(if (user == null) Change.Create else Change.Manage) }
    var name by remember { mutableStateOf(user?.username.orEmpty()) }
    var role by remember { mutableStateOf("user") }
    var current by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val requiresPassword = action == Change.Create || action == Change.Reset
    val validName = name.trim().matches(Regex("[A-Za-z0-9_.-]{3,30}"))
    val validPassword = password.codePointCount(0, password.length) >= 8
    val ready = (!requiresPassword || (validPassword && password == confirm && (!self || current.isNotEmpty()))) &&
        (action != Change.Create || validName) && (action != Change.Delete || confirm == name)

    fun submit() {
        if (!ready || busy) return
        busy = true
        message = null
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    if (user == null) Api.createAccount(name, password, role, token)
                    else if (action == Change.Delete) Api.deleteUser(user.id, token)
                    else Api.changeAccount(user.id, action.command, password, current, token)
                }
                if (Session.token != token) return@launch
                current = ""
                password = ""
                confirm = ""
                if (self) Session.signOut()
                else saved(when (action) {
                    Change.Create -> "Created $role account for ${name.trim().lowercase()}."
                    Change.Promote -> "$name is now an admin."
                    Change.Demote -> "$name is now a regular user."
                    Change.Enable -> "Enabled $name."
                    Change.Disable -> "Disabled $name."
                    Change.Reset -> "Password reset for $name."
                    Change.Delete -> "Deleted $name and their server data."
                    Change.Manage -> "Account updated."
                })
            } catch (e: Exception) {
                message = adminError(e, token)
            } finally {
                busy = false
            }
        }
    }
    AlertDialog(
        onDismissRequest = { if (!busy) dismiss() },
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        containerColor = rp.surfaceLow,
        title = { Txt(action.title, RpT.headlineSm) },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (user != null) {
                    Txt(user.username, RpT.titleMd)
                    Txt("${user.role} · " + if (user.active) "Active" else "Disabled", RpT.bodySm, rp.onSurfaceVariant)
                }
                when (action) {
                    Change.Create -> {
                        Field("Username", name, { name = it }, enabled = !busy)
                        Txt("3–30 letters, numbers, dots, underscores or hyphens.", RpT.bodySm,
                            if (name.isNotEmpty() && !validName) rp.error else rp.onSurfaceVariant)
                        ChipRow {
                            Chip("User", role == "user", { role = "user" }, enabled = !busy)
                            Chip("Admin", role == "admin", { role = "admin" }, enabled = !busy)
                        }
                        if (role == "admin") Txt("Admins can view all trips and manage other accounts.", RpT.bodyMd, rp.warning)
                    }
                    Change.Manage -> {
                        if (user != null && !self) {
                            val access = if (user.role == "admin") Change.Demote else Change.Promote
                            val status = if (user.active) Change.Disable else Change.Enable
                            OutlinePill(access.title, { action = access }, Modifier.fillMaxWidth())
                            OutlinePill(status.title, { action = status }, Modifier.fillMaxWidth(),
                                color = if (user.active) rp.error else rp.primary)
                            OutlinePill("Delete account", { action = Change.Delete }, Modifier.fillMaxWidth(), color = rp.error)
                        }
                        OutlinePill(if (self) "Change my password" else Change.Reset.title,
                            { action = Change.Reset }, Modifier.fillMaxWidth())
                    }
                    Change.Delete -> {
                        Txt("Permanently delete $name and all their trips, detections, jobs and snapshots from Azure? Local files on their phone remain. This cannot be undone.", RpT.bodyMd)
                        Field("Type $name to confirm", confirm, { confirm = it }, enabled = !busy)
                    }
                    Change.Promote -> Txt("Give this account access to all trips and account management? They will need to sign in again.", RpT.bodyMd)
                    Change.Demote -> Txt("End current sessions and remove admin access? Personal trips will stay available after sign-in.", RpT.bodyMd)
                    Change.Disable -> Txt("End current sessions and block sign-in? Saved trips will be kept.", RpT.bodyMd)
                    Change.Enable -> Txt("Allow this account to sign in again with its existing role?", RpT.bodyMd)
                    Change.Reset -> {
                        Txt(if (self) "You will sign out on all devices." else "The account will need to sign in with the new password.", RpT.bodyMd)
                        if (self) Field("Current password", current, { current = it }, password = true, enabled = !busy)
                    }
                }
                if (requiresPassword) {
                    Field("New password", password, { password = it }, password = true, enabled = !busy)
                    Txt("At least 8 characters", RpT.bodySm, if (password.isNotEmpty() && !validPassword) rp.error else rp.onSurfaceVariant)
                    Field("Confirm password", confirm, { confirm = it }, password = true, enabled = !busy)
                    if (confirm.isNotEmpty() && password != confirm) Txt("Passwords do not match.", RpT.bodySm, rp.error)
                }
                message?.let { Txt(it, RpT.bodyMd, rp.error) }
            }
        },
        confirmButton = {
            if (action != Change.Manage) PillButton(if (action == Change.Create) "Create $role" else action.title,
                { submit() }, enabled = ready, busy = busy,
                container = if (action in listOf(Change.Disable, Change.Demote, Change.Delete)) rp.error else rp.primary,
                content = if (action in listOf(Change.Disable, Change.Demote, Change.Delete)) rp.onError else rp.onPrimary)
        },
        dismissButton = { if (!busy) TextAction(if (action == Change.Manage) "Close" else "Cancel", dismiss) }
    )
}
