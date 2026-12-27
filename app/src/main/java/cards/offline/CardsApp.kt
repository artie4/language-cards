package cards.offline

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Locale

private val violet=Color(0xff6738ad)
private val gradient=Brush.horizontalGradient(listOf(violet,Color(0xff304fb4)))
@Composable
fun Action(label:String, enabled:Boolean=true, click:()->Unit) {
    Button(onClick=click,enabled=enabled,contentPadding=PaddingValues(0.dp),colors=ButtonDefaults.buttonColors(containerColor=Color.Transparent)) {
        val fill = if (enabled) Modifier.background(gradient)
            else Modifier.background(MaterialTheme.colorScheme.surfaceVariant)
        Box(fill.padding(horizontal = 16.dp, vertical = 10.dp)) {
            Text(label, color = if (enabled) Color.White else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = .55f))
        }
    }
}
@Composable
fun <T> Picker(label:String?, options:List<T>, current:T?, title:(T)->String, choose:(T)->Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick={open=true}) { Text(listOfNotNull(label, current?.let(title) ?: "Choose").joinToString(" · ")) }
        DropdownMenu(open,{open=false}) {
            options.forEach { DropdownMenuItem(text={Text(title(it))},onClick={open=false;choose(it)}) }
        }
    }
}
@Composable
fun CardsApp(m:CardsModel,retry:()->Unit) {
    var confirmExit by rememberSaveable { mutableStateOf(false) }
    val exitSession = {
        val session = m.session
        if (!m.busy && session != null) {
            if (session.remaining > 0 && session.kind != Kind.Review) confirmExit = true
            else m.session = null
        }
    }
    MaterialTheme(colorScheme=lightColorScheme(primary=violet,surface=Color.White,background=Color(0xfffaf9fd))) {
        BackHandler(m.session != null, onBack = exitSession)
        Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            Row(Modifier.fillMaxWidth().background(gradient).padding(8.dp),verticalAlignment=Alignment.CenterVertically) {
                if (m.ready) AppMenu(m)
                Text("Language Cards",color=Color.White,style=MaterialTheme.typography.headlineSmall)
            }
            key(m.page,m.workspace?.id,m.session!=null) {
                val scroll = rememberScrollState()
                val content = if (m.page == Page.Cards || m.page == Page.Archive) Modifier else Modifier.verticalScroll(scroll)
                Column(content.fillMaxWidth().padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                    if(!m.ready) {
                        if(m.busy) CircularProgressIndicator() else Action("Retry loading collection",click=retry)
                    } else if(m.session!=null) PracticeScreen(m,requireNotNull(m.session), exitSession)
                    else {
                        if (m.page != Page.Cards) m.workspace?.let { WorkspaceHeading(m, it) }
                        when(m.page) {
                            Page.Cards -> CollectionScreen(m)
                            Page.Archive -> ArchiveScreen(m)
                            Page.Backup -> BackupScreen(m)
                            Page.Scoreboard -> Scoreboard(m)
                            else -> SetupPractice(m)
                        }
                    }
                }
            }
        }
        if (confirmExit) {
            AlertDialog(
                onDismissRequest = { confirmExit = false },
                title = { Text("Leave this test?") },
                text = { Text(if (m.session?.exam == true) "Unfinished exams do not change your cards."
                    else "You'll lose your place in this session. Scores already recorded will be kept.") },
                confirmButton = {
                    OutlinedButton(onClick = {
                        confirmExit = false
                        m.session = null
                    }) { Text("Leave test") }
                },
                dismissButton = {
                    Button(onClick = { confirmExit = false }) { Text("Keep practicing") }
                }
            )
        }
        if(m.error.isNotEmpty()) AlertDialog(onDismissRequest={m.error=""},text={Text(m.error)},confirmButton={OutlinedButton(onClick={m.error=""}){Text("Close")}})
    }
}
@Composable
private fun AppMenu(model: CardsModel) {
    var expanded by remember { mutableStateOf(false) }
    var showAbout by rememberSaveable { mutableStateOf(false) }
    var choosingWorkspace by remember { mutableStateOf(false) }
    val close = { expanded = false; choosingWorkspace = false }
    Box {
        IconButton(
            onClick = { expanded = true },
            enabled = !model.busy,
            modifier = Modifier.semantics { contentDescription = "Open menu" }
        ) {
            Canvas(Modifier.size(22.dp)) {
                for (y in listOf(.25f, .50f, .75f)) {
                    drawLine(Color.White, Offset(0f, size.height * y),
                        Offset(size.width, size.height * y), 2.dp.toPx())
                }
            }
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = close,
            modifier = Modifier.widthIn(min = 250.dp, max = 320.dp)
        ) {
            model.workspace?.let { active ->
                Surface(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                    shape = RoundedCornerShape(12.dp),
                    color = Color(0xfff0eafb)
                ) {
                    Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                        Text("Current workspace", style = MaterialTheme.typography.labelMedium)
                        Text("${active.source} \u2192 ${active.target}",
                            style = MaterialTheme.typography.titleMedium, color = violet)
                    }
                }
                if (model.spaces.size > 1) {
                    DropdownMenuItem(
                        text = { Text(if (choosingWorkspace) "Hide workspaces" else "Switch workspace") },
                        onClick = { choosingWorkspace = !choosingWorkspace }
                    )
                }
                if (choosingWorkspace) {
                    model.spaces.filter { it.id != active.id }.forEach { workspace ->
                        DropdownMenuItem(
                            text = { Text("${workspace.source} \u2192 ${workspace.target}", Modifier.padding(start = 12.dp)) },
                            onClick = { close(); model.chooseSpace(workspace.id) }
                        )
                    }
                }
                HorizontalDivider(Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
            }
            val sections = listOf(
                "Collection" to listOf(Page.Cards, Page.Archive),
                "Practice" to listOf(Page.Review, Page.Test, Page.Scoreboard)
            )
            for ((label, pages) in sections) {
                Text(label, Modifier.padding(start = 16.dp, top = 8.dp),
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                for (page in pages) MenuPage(model, page, close)
            }
            HorizontalDivider(Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
            MenuPage(model, Page.Backup, close)
            DropdownMenuItem(
                text = { Text("About", style = MaterialTheme.typography.titleSmall) },
                modifier = Modifier.padding(horizontal = 8.dp),
                onClick = {
                    close()
                    showAbout = true
                }
            )
        }
    }
    if (showAbout) {
        AlertDialog(
            onDismissRequest = { showAbout = false },
            title = { Text("About Language Cards") },
            text = { Text("Version ${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE})") },
            confirmButton = {
                OutlinedButton(onClick = { showAbout = false }) { Text("Close") }
            }
        )
    }
}

@Composable
private fun MenuPage(model: CardsModel, page: Page, close: () -> Unit) {
    val selected = model.page == page
    val shape = RoundedCornerShape(10.dp)
    DropdownMenuItem(
        text = { Text(page.name, style = MaterialTheme.typography.titleSmall) },
        trailingIcon = if (selected) ({ Text("\u2713", color = violet) }) else null,
        modifier = Modifier.padding(horizontal = 8.dp).clip(shape)
            .background(if (selected) Color(0xfff0eafb) else Color.Transparent),
        onClick = {
            close()
            model.session = null
            model.page = page
        }
    )
}
@Composable
private fun WorkspaceHeading(model: CardsModel, active: Workspace) {
    var expanded by remember { mutableStateOf(false) }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = Color(0xfff0eafb)
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Text("Current workspace", style = MaterialTheme.typography.labelMedium)
            Text(
                "${active.source} \u2192 ${active.target}",
                style = MaterialTheme.typography.titleLarge,
                color = Color(0xff36205e)
            )
            val cardCount = model.cards.size
            Text(
                if (cardCount == 1) "1 card total" else "${cardCount} cards total",
                modifier = Modifier.padding(top = 4.dp),
                style = MaterialTheme.typography.bodySmall
            )
            val alternatives = model.spaces.filter { it.id != active.id }
            if (alternatives.isNotEmpty()) {
                Box {
                    OutlinedButton(onClick = { expanded = true }, enabled = !model.busy) {
                        Text("Switch workspace")
                    }
                    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                        alternatives.forEach { workspace ->
                            DropdownMenuItem(
                                text = { Text("${workspace.source} \u2192 ${workspace.target}") },
                                onClick = {
                                    expanded = false
                                    model.chooseSpace(workspace.id)
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}
@Composable
private fun BackupScreen(model: CardsModel) {
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) {
        it?.let(model::exportBackup)
    }
    val restore = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        it?.let(model::importBackup)
    }
    Text("Backup", style = MaterialTheme.typography.headlineMedium)
    Text("Export all workspaces, folders, active and archived cards, and card scores to a JSON file. Scoreboard history stays on this device.")
    Action("Export backup", !model.busy) { export.launch("language-cards-backup.json") }
    Text("Import merges matching language pairs, folder paths, and original card text, ignoring case. Changing a translation resets that card’s score.")
    Action("Import backup", !model.busy) {
        restore.launch(arrayOf("application/json", "text/*", "application/octet-stream"))
    }
    if (model.busy) CircularProgressIndicator()
    if (model.backupStatus.isNotEmpty()) Text(model.backupStatus)
}
@Composable
private fun Input(label:String,v:String,modifier: Modifier = Modifier,set:(String)->Unit) {
    OutlinedTextField(v,set,modifier.fillMaxWidth(),label={Text(label)},singleLine=true)
}
@Composable
private fun CollectionCard(item: Item, edit: () -> Unit) {
    Face(item, item.original, item.translation, item.transcription, onEdit = edit)
}

@Composable
private fun ColumnScope.CollectionScreen(m: CardsModel) {
    val workspace = m.workspace
    val activeFolder = m.folders.find { it.id == m.folder }
    val cards = m.cards
    var expanded by remember(workspace?.id) { mutableStateOf(emptySet<Long>()) }
    val visible = remember(m.tree, expanded) { m.tree.visibleExpanded(expanded) }
    val direct = remember(cards) { cards.groupBy(Card::folderId) }
    val counts = remember(cards) { cards.groupingBy(Card::folderId).eachCount() }
    val folderNames = remember(m.folders) { m.folders.associate { it.id to m.tree.label(it.id) } }
    var searching by rememberSaveable(workspace?.id) { mutableStateOf(false) }
    var query by rememberSaveable(workspace?.id) { mutableStateOf("") }
    var adding by rememberSaveable { mutableStateOf(false) }
    var editingId by rememberSaveable { mutableStateOf<Long?>(null) }

    val term = query.trim()
    val canSearch = term.codePoints().filter { Character.isLetter(it) }.limit(3).count() == 3L
    val results = remember(cards, workspace, searching, term, canSearch, m.collectionOrder) {
        val source = if (searching && workspace != null) {
            if (canSearch) cards.filter { card ->
                matchesWordStart(card.original, term) || matchesWordStart(card.translation, term)
            } else emptyList()
        } else emptyList()
        ordered(source.map(Card::item), m.collectionOrder)
    }
    val sorted = remember(direct, expanded, visible, m.collectionOrder) {
        visible.filter { it.id in expanded }.associate { folder ->
            folder.id to ordered(direct[folder.id].orEmpty().map(Card::item), m.collectionOrder)
        }
    }
    val cardsById = remember(cards) { cards.associateBy(Card::id) }

    LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                workspace?.let { WorkspaceHeading(m, it) }
                key(workspace?.id) {
                    CollectionSetup(m)
                }
                if (activeFolder != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) {
                            if (searching) Text("Search workspace", style = MaterialTheme.typography.titleMedium)
                            else Picker("Card order", Order.entries.filter { it != Order.Shuffle },
                                m.collectionOrder, { it.name }) { m.collectionOrder = it }
                        }
                        if (searching) {
                            OutlinedButton(onClick = { searching = false; query = "" }) { Text("Close search") }
                        } else {
                            if (expanded.isNotEmpty()) TextButton({ expanded = emptySet() }) { Text("Collapse all") }
                            SearchButton { searching = true }
                        }
                    }
                    if (searching) {
                        val focus = remember { FocusRequester() }
                        Input("Original or translation", query, Modifier.focusRequester(focus)) { query = it }
                        LaunchedEffect(Unit) { focus.requestFocus() }
                        when {
                            !canSearch -> Text("Enter at least 3 letters to search across all folders.")
                            results.isEmpty() -> Text("No matching cards.")
                        }
                    }
                }
            }
        }
        if (searching) {
            items(results, key = { it.id }) { item ->
                Column {
                    Text(folderNames[item.folderId].orEmpty(), style = MaterialTheme.typography.labelMedium)
                    CollectionCard(item) { if (!m.busy) editingId = item.id }
                }
            }
        } else if (workspace != null) {
            for (folder in visible) {
                val id = folder.id
                val open = id in expanded
                val indent = ((m.tree.paths.getValue(id).size - 1) * 16).dp
                item(key = "folder-$id") {
                    val total = remember(m.tree, counts) { m.tree.group(id, counts).total }
                    Row(
                        Modifier.fillMaxWidth().padding(start = indent)
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (open) Color(0xffeee9fa) else Color.White)
                            .clickable(onClickLabel = if (open) "Collapse folder" else "Expand folder") {
                                expanded = if (open) expanded - id else expanded + id
                            }.heightIn(min = 56.dp).padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(androidx.compose.ui.res.painterResource(R.drawable.ic_folder), null, tint = violet)
                        Text(folder.name, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                        Text(total.toString(), style = MaterialTheme.typography.labelLarge, color = violet)
                        Text(if (open) "▾" else "▸", color = violet, fontSize = 20.sp)
                    }
                }
                if (open) {
                    item(key = "actions-$id") {
                        Row(Modifier.padding(start = indent + 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            TextButton(enabled = !m.busy, onClick = { m.folder = id; adding = true }) {
                                Text("+ Add card")
                            }
                            CollectionActions(m, workspace, folder)
                        }
                    }
                    val rows = direct[id].orEmpty()
                    if (rows.isNotEmpty()) {
                        items(sorted[id].orEmpty(), key = { it.id }) { item ->
                            Box(Modifier.padding(start = indent + 12.dp)) {
                                CollectionCard(item) { if (!m.busy) editingId = item.id }
                            }
                        }
                    }
                }
            }
        }
    }

    val editing = editingId?.let(cardsById::get)
    if (adding || editing != null) {
        val close = { adding = false; editingId = null }
        AlertDialog(
            onDismissRequest = { if (!m.busy) close() },
            title = { Text(if (editing == null) "Add card" else "Edit card") },
            text = {
                Column(
                    Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (editing == null) Text(m.tree.label(m.folder))
                    if (editing == null) direct[m.folder]?.lastOrNull()?.let {
                        Text("Last added: ${it.original} · ${it.translation}")
                    }
                    CardForm(m, editing, close)
                }
            },
            confirmButton = {
                OutlinedButton(onClick = close, enabled = !m.busy) {
                    Text(if (editing == null) "Done" else "Cancel")
                }
            }
        )
    }
}

@Composable
private fun SearchButton(onClick: () -> Unit) {
    OutlinedIconButton(
        onClick = onClick,
        modifier = Modifier.semantics { contentDescription = "Search workspace" }
    ) {
        Canvas(Modifier.size(20.dp)) {
            val stroke = 2.dp.toPx()
            drawCircle(violet, radius = size.width * .27f,
                center = Offset(size.width * .39f, size.height * .39f), style = Stroke(stroke))
            drawLine(violet, Offset(size.width * .59f, size.height * .59f),
                Offset(size.width * .88f, size.height * .88f), stroke)
        }
    }
}

@Composable
private fun CollectionSetup(m: CardsModel) {
    var newSpace by remember { mutableStateOf(false) }
    var newFolder by remember { mutableStateOf(false) }
    m.workspace?.let { active ->
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { newSpace = !newSpace }) { Text("New workspace") }
            CollectionActions(m, active, null)
        }
    }
    if(m.workspace==null || newSpace) {
        var a by remember { mutableStateOf("") }; var b by remember { mutableStateOf("") }
        Input("Original language",a){a=it.take(2000)}; Input("Translation language",b){b=it.take(2000)}
        Action("Create workspace",!m.busy && a.isNotBlank() && b.isNotBlank()){m.newSpace(a,b)}
    }
    if(m.workspace==null) return
    OutlinedButton(onClick={newFolder=!newFolder}) { Text("New folder") }
    if(newFolder || m.folders.isEmpty()) {
        var name by remember { mutableStateOf("") }
        var parent by remember(m.folders) { mutableLongStateOf(0L) }
        val options = listOf(0L) + m.folders.map { it.id }.filter { m.tree.paths.getValue(it).size < 3 }
        Picker("Parent", options, parent, { if (it == 0L) "Top level" else m.tree.label(it) }) { parent = it }
        Input("Folder name",name){name=it.take(2000)}
        Action("Create folder",!m.busy && name.isNotBlank()) { m.newFolder(name, parent.takeIf { it != 0L });newFolder=false }
    }
}
@Composable
private fun CardForm(m: CardsModel, c: Card?, close: () -> Unit) {
    var a by remember { mutableStateOf(c?.original.orEmpty()) };var b by remember { mutableStateOf(c?.translation.orEmpty()) }
    var t by remember { mutableStateOf(c?.transcription.orEmpty()) }
    var dest by remember { mutableLongStateOf(c?.folderId ?: m.folder) }
    var confirm by remember { mutableStateOf(false) }
    val originalFocus = remember { FocusRequester() }
    var successfulAdds by remember { mutableIntStateOf(0) }
    if (c == null) {
        LaunchedEffect(successfulAdds) { originalFocus.requestFocus() }
    }
    val originalModifier = if (c == null) Modifier.focusRequester(originalFocus) else Modifier
    Input(m.workspace!!.source, a, originalModifier) { a = it }
    Input(m.workspace!!.target, b) { b = it }
    Input("Transcription (optional)", t) { t = it }
    if(c!=null) Picker("Save in folder",m.folders,m.folders.find { it.id==dest },{m.tree.label(it.id)}){dest=it.id}
    Action(if(c==null)"Add card" else "Save changes",!m.busy && a.isNotBlank() && b.isNotBlank()){
        m.saveCard(c, dest, a, b, t) {
            if (c == null) {
                a = ""
                b = ""
                t = ""
                successfulAdds++
            } else close()
        }
    }
    if(c!=null) {
        OutlinedButton(onClick = { confirm = true }, enabled = !m.busy) { Text("Archive card") }
        if (confirm) AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("Archive card?") },
            text = { Text("You can restore “${c.original}” from Archive. Unsaved edits will be discarded.") },
            confirmButton = {
                TextButton(onClick = { confirm = false; m.setArchived(c, true) }) { Text("Archive") }
            },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } }
        )
    }
}
@Composable
private fun RatingDot(item: Item) {
    var details by remember(item.id) { mutableStateOf(false) }
    val hue = item.score * 4f
    Box(Modifier.size(48.dp).clip(CircleShape).clickable(onClickLabel = "Card progress") { details = true },
        contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(26.dp).shadow(4.dp, CircleShape)) {
            drawCircle(Brush.radialGradient(
                listOf(Color.hsl(hue, .85f, .85f), Color.hsl(hue, .8f, .54f),
                    Color.hsl(hue, .72f, .39f), Color.hsl(hue, .85f, .17f)),
                center = Offset(size.width * .32f, size.height * .26f), radius = size.width * .78f))
            drawCircle(Color.White.copy(alpha = .85f), size.width * .085f,
                Offset(size.width * .3f, size.height * .25f))
        }
    }
    if (details) AlertDialog(onDismissRequest = { details = false },
        title = { Text("Card progress") },
        text = {
            Column {
                Text("Score  ${item.score} / 30")
                Text("Correct in a row  ${item.correctSeries}")
                Text("Incorrect in a row  ${item.incorrectSeries}")
                if (item.score < 30) Text("Next rank  ${(item.score / 10 + 1) * 10}")
            }
        },
        confirmButton = { TextButton(onClick = { details = false }) { Text("Close") } })
}

@Composable
private fun CalendarButton(item: Item) {
    var open by remember { mutableStateOf(false) }
    IconButton(
        onClick = { open = true },
        modifier = Modifier.semantics { contentDescription = "Date added" }
    ) {
        Canvas(Modifier.size(20.dp)) {
            val ink = Color.Gray
            val stroke = 1.5.dp.toPx()
            drawRect(ink, Offset(size.width * .16f, size.height * .22f),
                Size(size.width * .68f, size.height * .64f), style = Stroke(stroke))
            drawLine(ink, Offset(size.width * .16f, size.height * .43f),
                Offset(size.width * .84f, size.height * .43f), stroke)
            for (x in listOf(.34f, .66f)) {
                drawLine(ink, Offset(size.width * x, size.height * .12f),
                    Offset(size.width * x, size.height * .30f), stroke)
            }
        }
    }
    if (open) AlertDialog(
        onDismissRequest = { open = false },
        title = { Text("Date added") },
        text = {
            val date = item.date?.let { raw ->
                runCatching { DateFormat.getDateInstance().format(SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(raw)!!) }
                    .getOrDefault(raw)
            }
            Text(date ?: "Date unavailable for this older card.")
        },
        confirmButton = { OutlinedButton(onClick = { open = false }) { Text("Close") } }
    )
}

@Composable
private fun EditCardButton(onClick: () -> Unit) {
    IconButton(
        onClick = onClick,
        modifier = Modifier.semantics { contentDescription = "Edit card" }
    ) {
        Canvas(Modifier.size(20.dp)) {
            val pencil = androidx.compose.ui.graphics.Path().apply {
                moveTo(size.width * .15f, size.height * .85f)
                lineTo(size.width * .22f, size.height * .57f)
                lineTo(size.width * .65f, size.height * .14f)
                lineTo(size.width * .86f, size.height * .35f)
                lineTo(size.width * .43f, size.height * .78f)
                close()
            }
            drawPath(pencil, violet, style = Stroke(1.5.dp.toPx()))
        }
    }
}

@Composable
private fun CardText(text: String, main: Boolean) {
    val long = text.codePointCount(0, text.length) >= 45
    val size = if (main) { if (long) 22 else 28 } else { if (long) 17 else 20 }
    Text(text, fontSize = size.sp, lineHeight = (size + 6).sp)
}

@Composable
fun Face(item: Item, front: String, answer: String?, transcription: String,
    practice: Boolean = false, onEdit: (() -> Unit)? = null, outline: Color = Color.Transparent) {
    Surface(Modifier.fillMaxWidth().padding(vertical = 3.dp), shape = RoundedCornerShape(14.dp),
        shadowElevation = 4.dp, color = Color.White, border = BorderStroke(3.dp, outline)) {
        BoxWithConstraints {
            val cardHeight = if (practice) (maxWidth * .75f).coerceAtMost(300.dp) else 0.dp
            Column(Modifier.fillMaxWidth().heightIn(min = cardHeight).padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.SpaceBetween) {
                Box(Modifier.align(Alignment.End).padding(top = 4.dp)) { RatingDot(item) }
                Column(
                    Modifier.fillMaxWidth().padding(vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CardText(front, main = true)
                    if (answer != null) CardText(answer, main = false)
                    if (transcription.isNotBlank()) Text(transcription, color = Color.DarkGray)
                }
                Row(Modifier.align(Alignment.End)) {
                    if (onEdit != null) EditCardButton(onEdit)
                    CalendarButton(item)
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.ArchiveScreen(m: CardsModel) {
    var pending by remember { mutableStateOf<Card?>(null) }
    Text("Archive (${m.archived.size})", style = MaterialTheme.typography.headlineSmall)
    if (m.archived.isEmpty()) {
        Text("No archived cards in this workspace. Open a card for editing to archive it.")
        return
    }
    LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        items(m.archived, key = { it.id }) { card ->
            ElevatedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(m.tree.label(card.folderId), style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary)
                    Text(card.original, style = MaterialTheme.typography.titleLarge)
                    if (card.transcription.isNotBlank()) Text(card.transcription)
                    Text(card.translation, style = MaterialTheme.typography.bodyLarge)
                    Row {
                        TextButton(enabled = !m.busy, onClick = { m.setArchived(card, false) }) { Text("Restore") }
                        TextButton(enabled = !m.busy, onClick = { pending = card }) {
                            Text("Delete forever", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        }
    }
    pending?.let { card ->
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text("Delete permanently?") },
            text = { Text("“${card.original}” and its score will be lost. This cannot be undone.") },
            confirmButton = {
                TextButton(onClick = { pending = null; m.deletePermanently(card) }, enabled = !m.busy) {
                    Text("Delete forever", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { pending = null }) { Text("Cancel") } }
        )
    }
}
