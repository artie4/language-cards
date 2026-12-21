package cards.offline

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

private enum class Operation(val title: String, val deleting: Boolean, val forFolder: Boolean) {
    RenameFolder("Rename folder", false, true),
    RenameWorkspace("Rename workspace", false, false),
    DeleteFolder("Delete folder", true, true),
    DeleteWorkspace("Delete workspace", true, false)
}

@Composable
internal fun CollectionActions(model: CardsModel, workspace: Workspace, folder: Folder?) {
    var expanded by remember { mutableStateOf(false) }
    var pending by remember(workspace, folder) { mutableStateOf<Operation?>(null) }
    val danger = MaterialTheme.colorScheme.error
    Box {
        OutlinedButton(enabled = !model.busy, onClick = { expanded = true }) { Text(if (folder == null) "Manage" else "Manage folder") }
        DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
            Operation.entries.forEach { op ->
                if (op.forFolder == (folder != null)) {
                    DropdownMenuItem(
                        text = { Text(op.title, color = if (op.deleting) danger else LocalContentColor.current) },
                        onClick = { expanded = false; pending = op }
                    )
                }
            }
        }
    }
    val op = pending ?: return
    val target = if (op.forFolder) requireNotNull(folder) else null
    val name = target?.let { model.tree.label(it.id) } ?: workspace.displayName
    var first by remember(op) { mutableStateOf(target?.name ?: workspace.source) }
    var second by remember(op) { mutableStateOf(workspace.target) }
    var typed by remember(op) { mutableStateOf("") }
    val valid = when (op) {
        Operation.DeleteWorkspace -> workspace.confirmedBy(typed)
        Operation.DeleteFolder -> true
        Operation.RenameWorkspace -> first.isNotBlank() && second.isNotBlank()
        Operation.RenameFolder -> first.isNotBlank()
    }
    val close = { pending = null }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(op.title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(name, style = MaterialTheme.typography.titleMedium)
                if (op.deleting) {
                    val ids = target?.let { model.tree.branch(it.id) }
                    val count = model.cards.count { ids == null || it.folderId in ids }
                    val archived = model.archived.count { ids == null || it.folderId in ids }
                    if (archived > 0) Text("Archived cards also permanently deleted: $archived", color = danger)
                    Text("Folders to delete (including subfolders): ${ids?.size ?: model.folders.size}")
                    if (target == null) Text("Scoreboard history will also be deleted.")
                    Text("Cards to delete: $count")
                    Text("This permanently deletes the ${if (target == null) "workspace" else "folder"} and its contents. This cannot be undone.")
                    if (target == null) {
                        Text("Type the workspace name exactly. You can use -> for the arrow.")
                        OutlinedTextField(typed, { typed = it }, label = { Text("Workspace name") },
                            singleLine = true, modifier = Modifier.fillMaxWidth())
                    }
                } else {
                    OutlinedTextField(first, { first = it }, singleLine = true,
                        label = { Text(if (target == null) "Original language" else "Folder name") })
                    if (target == null) {
                        OutlinedTextField(second, { second = it }, singleLine = true,
                            label = { Text("Translation language") })
                    }
                }
            }
        },
        dismissButton = { OutlinedButton(onClick = close) { Text("Cancel") } },
        confirmButton = {
            Button(
                enabled = valid && !model.busy,
                colors = if (op.deleting) ButtonDefaults.buttonColors(containerColor = danger,
                    contentColor = MaterialTheme.colorScheme.onError) else ButtonDefaults.buttonColors(),
                onClick = {
                    when (op) {
                        Operation.DeleteWorkspace -> model.deleteWorkspace(workspace, typed)
                        Operation.DeleteFolder -> model.deleteFolder(requireNotNull(target))
                        Operation.RenameWorkspace -> model.renameWorkspace(workspace, first, second)
                        Operation.RenameFolder -> model.renameFolder(requireNotNull(target), first)
                    }
                    close()
                }
            ) { Text(if (op.deleting) "Delete" else "Save") }
        }
    )
}
