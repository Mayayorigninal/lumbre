package lumbre.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import lumbre.app.datos.BY_NAME
import lumbre.app.datos.fold
import lumbre.nucleo.*
import java.time.*
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

// «Próximos»: cuándo se espera el siguiente capítulo de cada manga, en agenda y en calendario (nucleo/Previsto.kt). Solo se enseña un día
// concreto cuando se puede confiar en él; lo demás se dice con un margen y no entra en el calendario.

private val ES = Locale.forLanguageTag("es")
private fun up(t: String) = t.replaceFirstChar { it.uppercase() }
private fun dateOf(t: Long): LocalDate = Instant.ofEpochMilli(t).atZone(ZoneId.systemDefault()).toLocalDate()

private class Espera(val m: Rec, val p: Previsto, val checked: Long, now: Long) {
    val title = m.str("title") ?: ""; val left = m.long("left"); private val at = p.late ?: p.from
    /** Ya podría haber salido y Lumbre no ha mirado desde entonces: no es que vaya con retraso, es que no se sabe. */
    val blind = when (p.trust) { null -> false; Seguro.LOOSE -> now > (p.last ?: now) + p.every * DAY && checked < now - 3 * DAY; else -> at != null && at <= now && checked < if (p.late != null) startOf(now) else at }
    val next = m.str("top")?.toDoubleOrNull()?.let { "Cap. ${plainNumber(it + 1)}" }
}
private enum class Marca { OUT, LIKELY, TOLD }
private class Dia(val e: Espera, val kind: Marca)

@Composable
fun NextTab(s: Estado) {
    val all = mangas(s) ?: return; s.prefs.version.intValue; val busy = s.app.tareas.of("capitulos")
    if (all.isEmpty()) return Empty("clock", "Nada previsto", "Cuando sigas un manga verás aquí cuándo se espera su próximo capítulo.")
    val every by produceState<List<Espera>?>(null, all, busy) { value = withContext(Dispatchers.IO) { val now = System.currentTimeMillis(); val checks = s.manga.lista.checks(); all.filter(s.manga::asks).map { Espera(it, s.manga.plan(it, now), checks[it.id] ?: 0, now) } } }
    val got = every ?: return Waiting("Calculando fechas…")
    var cat by rememberSaveable { mutableStateOf<String?>(null) }; val mine = s.prefs.local("nextMine"); val month = s.prefs.localStr("nextView") == "month"; val q = Buscado(s.query ?: ""); val wide = LocalConfiguration.current.screenWidthDp >= 840
    val hidden = s.prefs.of("manga").strs("hidden"); val cats = remember(all) { s.manga.cats(all) }.filter { s.app.hiddenOpen || it !in hidden }
    val list = remember(got, q, cat, mine) { got.filter { q.hits(it.title) && (cat == null || cat in it.m.strs("cats")) && !(mine && it.left > 0) } }; val blind = list.filter { it.blind }
    val bar: @Composable () -> Unit = { Chips {
        if (!wide) { Chip("Agenda", !month) { s.prefs.saveLocal("nextView" to j("agenda")) }; Chip("Calendario", month, "clock") { s.prefs.saveLocal("nextView" to j("month")) } }
        if (blind.isNotEmpty() && busy == null) Chip("Mirar los atrasados (${blind.size})", icon = "sync") { s.manga.refreshAll(blind.map { it.m.id }) }
        if (cats.isNotEmpty()) Chip(cat ?: "Categorías", cat != null) { s.menu("Categorías", listOf(Option(null, "Todas", cat == null) { cat = null }) + cats.map { c -> Option(if (c in hidden) "lock" else null, c, cat == c) { cat = c } }) }
        Chip("Solo los que llevo al día", mine) { s.prefs.saveLocal("nextMine" to j(!mine)) }
    } }
    if (wide) Column(Modifier.fillMaxSize()) { bar(); Row(Modifier.weight(1f)) { Agenda(s, list, Modifier.weight(1f)); VerticalDivider(color = pal.line); Month(s, list, Modifier.weight(1.15f)) } }
    else if (month) Month(s, list, Modifier.fillMaxSize(), bar) else Agenda(s, list, Modifier.fillMaxSize(), bar)
}

// ---- Agenda ----

@Composable
private fun Agenda(s: Estado, list: List<Espera>, modifier: Modifier, bar: (@Composable () -> Unit)? = null) {
    val now = remember(list) { System.currentTimeMillis() }; val open = rememberSaveable(saver = androidx.compose.runtime.saveable.listSaver({ it.toList() }, { it.toMutableStateList() })) { mutableStateListOf<String>() }
    val (days, later) = remember(list) {
        val left = list.toMutableList(); val take = { f: (Espera) -> Boolean -> left.filter(f).also { left.removeAll(it.toSet()) } }; val blind = take { it.blind }; val late = take { it.p.late != null && it.p.trust != Seguro.LOOSE }
        val dated = take { it.p.day != null }.sortedWith(compareBy<Espera> { it.p.day }.thenBy(BY_NAME) { it.title }); val span = take { it.p.trust == Seguro.SPAN }.sortedBy { it.p.from }; val loose = take { it.p.trust == Seguro.LOOSE }.sortedBy { (it.p.last ?: 0) + it.p.every * DAY }
        val paused = take { it.p.paused }.sortedBy { it.p.back ?: Long.MAX_VALUE }; val ended = take { it.p.ended }
        (listOf("Sin mirar desde que tocaba" to blind, "Van con retraso" to late.sortedBy { it.p.late }) + dated.groupBy { up(dayName(it.p.day!!, now)) }.toList() + listOf("Sin día exacto" to span, "Irregulares" to loose)).filter { it.second.isNotEmpty() } to
            listOf("En pausa" to paused, "Terminados" to ended, "Sin fechas suficientes" to left.toList()).filter { it.second.isNotEmpty() }
    }
    Quick(modifier = modifier) { st -> LazyColumn(Modifier.fillMaxSize(), st, contentPadding = bottom()) {
        item { Column { bar?.invoke(); Small(if (days.isEmpty()) "No hay ninguno con fecha." else "Son estimaciones, salvo lo que ponga «anunciado». Solo se da un día cuando ese manga suele cumplir.", Modifier.padding(18.dp, 8.dp)) } }
        for ((k, l) in days) { item(k) { Group(if (k in setOf("Irregulares", "Sin día exacto")) "$k (${l.size})" else k) }; rows(s, k, l, now) }
        for ((k, l) in later) { val on = k in open; item(k) { Row(Modifier.fillMaxWidth().clickable { if (on) open -= k else open += k }.padding(18.dp, 12.dp).semantics { heading() }, verticalAlignment = Alignment.CenterVertically) { Text("$k (${l.size})", Modifier.weight(1f), pal.acc, fontWeight = FontWeight.SemiBold); Ico(if (on) "up" else "down", Modifier.size(18.dp), pal.mut) } }; if (on) rows(s, k, l, now) }
    } }
}
private fun LazyListScope.rows(s: Estado, k: String, l: List<Espera>, now: Long) = items(l, { "$k ${it.m.id}" }) { e -> WaitRow(s, e, line(e, now)) }
private fun line(e: Espera, now: Long): String { val p = e.p; val d = { t: Long -> art(dayName(t, now)) }
    return listOfNotNull(e.next?.takeIf { !p.ended }, when {
        p.trust == null -> hint(p).ifEmpty { e.m.str("status") }; e.blind && p.trust != Seguro.LOOSE -> "se esperaba ${d(p.late ?: p.from!!)}"
        p.late != null && p.trust != Seguro.LOOSE -> "se esperaba ${d(p.late!!)}" + (p.day?.let { "; quizá ${d(it)}" } ?: ""); p.day != null -> hint(p)
        p.trust == Seguro.SPAN && p.to != null -> if (p.from == p.to) "se espera ${d(p.from!!)}" else "entre ${short(p.from!!)} y ${short(p.to!!)}"; else -> hint(p) },
        if (e.blind) (if (e.checked > 0) "sin mirar desde ${ago(e.checked).removePrefix("hace ").let { if (it == ago(e.checked)) "el $it" else "hace $it" }}" else "sin mirar todavía") else null).joinToString(" · ") }
private fun short(t: Long) = "el " + DateTimeFormatter.ofPattern("d 'de' MMM", ES).format(dateOf(t))
@Composable
private fun WaitRow(s: Estado, e: Espera, text: String) = Row(Modifier.fillMaxWidth().clickable { s.openManga(e.m) }.padding(18.dp, 6.dp, 4.dp, 6.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
    Pic(s, e.m.str("cover"), e.m.id, "", Modifier.size(40.dp, 58.dp), e.m.long("cov"))
    Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) { Text(e.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis); Small(text, lines = 2); if (e.left > 0) Small(few(e.left.toInt(), "capítulo sin leer", "capítulos sin leer"), color = pal.amber) }
    IconBtn("more", "Opciones de ${e.title}", tint = pal.mut) { s.menu(e.title, listOf(Option("book", "Ver su ficha") { s.openManga(e.m) }, Option("sync", "Mirar ahora si ha salido") { s.manga.refreshAll(listOf(e.m.id)) }, Option("clock", "Corregir cuándo sale") { s.paceSheet(e.m) })) }
}

// ---- Calendario ----

@Composable
private fun Month(s: Estado, list: List<Espera>, modifier: Modifier, bar: (@Composable () -> Unit)? = null) {
    val today = LocalDate.now(); var at by rememberSaveable { mutableStateOf(YearMonth.now().toString()) }; val month = YearMonth.parse(at); var pick by rememberSaveable { mutableStateOf(today.toString()) }; val day = LocalDate.parse(pick)
    val by = remember(list) { val o = HashMap<LocalDate, ArrayList<Dia>>()
        for (e in list) { val told = e.p.trust == Seguro.TOLD; for (t in e.p.dates) o.getOrPut(dateOf(t)) { ArrayList() } += Dia(e, if (told) Marca.TOLD else Marca.LIKELY); val seen = HashSet<LocalDate>(); for (c in e.m.objs("chapters")) { val d = dateOf(c.long("date")); if (d <= today && seen.add(d)) o.getOrPut(d) { ArrayList() } += Dia(e, Marca.OUT) } }
        o.values.forEach { l -> l.sortWith(compareBy<Dia> { it.kind != Marca.TOLD }.thenBy(BY_NAME) { it.e.title }) }; o as Map<LocalDate, List<Dia>> }
    val go = { m: YearMonth -> at = m.toString() }; val none = remember(list) { list.count { it.p.trust == Seguro.SPAN || it.p.trust == Seguro.LOOSE } }
    LazyColumn(modifier, contentPadding = bottom()) {
        item { Column {
            bar?.invoke()
            Row(Modifier.fillMaxWidth().padding(8.dp, 2.dp), verticalAlignment = Alignment.CenterVertically) { IconBtn("prev", "Mes anterior") { go(month.minusMonths(1)) }; Text(up(DateTimeFormatter.ofPattern("MMMM 'de' yyyy", ES).format(month)), Modifier.weight(1f), textAlign = TextAlign.Center, fontWeight = FontWeight.SemiBold, fontSize = 17.sp); if (month != YearMonth.now()) TextButton({ go(YearMonth.now()); pick = today.toString() }) { Text("Hoy") }; IconBtn("next", "Mes siguiente") { go(month.plusMonths(1)) } }
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) { for (w in DayOfWeek.entries) Text(w.getDisplayName(TextStyle.SHORT, ES).take(3), Modifier.weight(1f), pal.mut, fontSize = 12.sp, textAlign = TextAlign.Center) }
            BoxWithConstraints(Modifier.fillMaxWidth().padding(8.dp, 4.dp)) { val art = maxWidth / 7 >= 78.dp; val first = month.atDay(1).let { it.minusDays((it.dayOfWeek.value - 1).toLong()) }; val weeks = (month.atDay(1).dayOfWeek.value - 1 + month.lengthOfMonth() + 6) / 7
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) { for (w in 0 until weeks) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp)) { for (i in 0..6) { val d = first.plusDays(w * 7L + i); if (YearMonth.from(d) != month) Spacer(Modifier.weight(1f)) else Cell(s, d, by[d].orEmpty(), d == today, d == day, art, Modifier.weight(1f)) { pick = d.toString() } } } } }
            Row(Modifier.padding(18.dp, 6.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) { for ((k, n) in listOf(Marca.OUT to "salió", Marca.LIKELY to "probable", Marca.TOLD to "anunciado")) Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) { Dot(k); Small(n) } }
            if (none > 0) Small("${few(none, "manga no tiene", "mangas no tienen")} un día fiable y ${if (none == 1) "sale" else "salen"} solo en la agenda.", Modifier.padding(18.dp, 2.dp)); HorizontalDivider(Modifier.padding(top = 8.dp), color = pal.line)
            Group(up(dayName(startOf(day.atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli())))); if (by[day].isNullOrEmpty()) Small(if (day > today.plusDays(62)) "Es demasiado pronto para saberlo." else if (day > today) "Nada previsto con seguridad para este día." else if (day == today) "Nada por ahora." else "No salió nada.", Modifier.padding(18.dp, 4.dp))
        } }
        if (YearMonth.from(day) == month) items(by[day].orEmpty(), { it.e.m.id }) { x -> WaitRow(s, x.e, when (x.kind) { Marca.OUT -> "salió"; Marca.TOLD -> listOfNotNull(x.e.next, "anunciado").joinToString(" · "); Marca.LIKELY -> hint(x.e.p) + (if (x.e.p.day?.let(::dateOf) == day) x.e.next?.let { " · $it" } ?: "" else "") }) }
    }
}
@Composable private fun Dot(k: Marca, size: Int = 7) = Box(Modifier.size(size.dp).clip(CircleShape).then(if (k == Marca.LIKELY) Modifier.border(1.5.dp, pal.acc, CircleShape) else Modifier.background(if (k == Marca.TOLD) pal.amber else pal.mut)))
@Composable
private fun Cell(s: Estado, d: LocalDate, l: List<Dia>, today: Boolean, on: Boolean, art: Boolean, modifier: Modifier, onClick: () -> Unit) = Column(modifier.height(if (art) 86.dp else 52.dp).clip(MaterialTheme.shapes.small).background(if (l.isEmpty()) androidx.compose.ui.graphics.Color.Transparent else pal.card)
    .then(if (on) Modifier.border(2.dp, pal.acc, MaterialTheme.shapes.small) else Modifier).clickable(onClick = onClick).semantics(mergeDescendants = true) { contentDescription = "${d.dayOfMonth}: " + if (l.isEmpty()) "nada" else few(l.size, "manga", "mangas") }.padding(4.dp), Arrangement.spacedBy(3.dp), Alignment.CenterHorizontally) {
    Text("${d.dayOfMonth}", color = if (today) pal.amber else pal.fg, fontWeight = if (today) FontWeight.Bold else null, fontSize = 13.sp, lineHeight = 16.sp)
    if (art && l.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.Bottom) { for (x in l.take(2)) Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) { Pic(s, x.e.m.str("cover"), x.e.m.id, "", Modifier.size(28.dp, 40.dp), x.e.m.long("cov")); Dot(x.kind, 6) }; if (l.size > 2) Text("+${l.size - 2}", color = pal.mut, fontSize = 11.sp) }
    else if (l.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) { for (x in l.distinctBy { it.kind }) Dot(x.kind); if (l.size > 1) Text("${l.size}", color = pal.mut, fontSize = 11.sp, lineHeight = 12.sp) }
}

// ---- Corregir el ritmo ----

fun Estado.paceSheet(m: Rec) {
    val was = m["pace"] as? JsonObject; val nums = { k: String -> (was?.get(k) as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content?.toIntOrNull() }.orEmpty() }
    val kind = mutableStateOf(when { was == null -> "auto"; was.yes("off") -> "off"; "w" in was -> "w"; "d" in was -> "d"; else -> "n" }); val week = mutableStateListOf<Int>().apply { addAll(nums("w")) }; val month = mutableStateOf(nums("d").joinToString(", ")); val every = mutableStateOf(was?.long("n")?.takeIf { it > 0 }?.toString() ?: "")
    val days = { Regex("\\d+").findAll(month.value).map { it.value.toIntOrNull() ?: 0 }.toList() }; val n = { every.value.trim().toIntOrNull() ?: 0 }
    val good = { when (kind.value) { "w" -> week.isNotEmpty(); "d" -> days().let { l -> l.isNotEmpty() && l.all { it in 1..31 } }; "n" -> n() in 1..365; else -> true } }
    sheet("Cuándo sale", actions = { close -> Main("Guardar", enabled = good()) { val p: JsonElement = when (kind.value) { "off" -> JsonObject(mapOf("off" to j(true))); "w" -> JsonObject(mapOf("w" to JsonArray(week.sorted().map { j(it) }))); "d" -> JsonObject(mapOf("d" to JsonArray(days().distinct().sorted().map { j(it) }))); "n" -> JsonObject(mapOf("n" to j(n()))); else -> JsonNull }
        close(); task { io { manga.put(m.id, "pace" to p) }; toast(if (p is JsonNull) "Vuelve a calcularlo Lumbre" else "Guardado") } } }) { Column(Modifier.padding(horizontal = 20.dp)) {
        Small("Si sabes cuándo sale «${m.str("title")}», manda lo que digas tú.")
        for ((k, t) in listOf("auto" to "Que lo calcule Lumbre", "w" to "Ciertos días de la semana", "d" to "Ciertos días del mes", "n" to "Cada varios días", "off" to "Está en pausa")) {
            Row(Modifier.fillMaxWidth().clickable { kind.value = k }.padding(vertical = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { RadioButton(kind.value == k, null); Text(t) }
            if (kind.value == k) when (k) {
                "w" -> Chips { for (w in DayOfWeek.entries) Chip(w.getDisplayName(TextStyle.SHORT, ES), w.value in week) { if (w.value in week) week -= w.value else week += w.value } }
                "d" -> OutlinedTextField(month.value, { month.value = it }, Modifier.fillMaxWidth().padding(vertical = 6.dp), label = { Text("Días, por ejemplo 10, 25") }, singleLine = true)
                "n" -> OutlinedTextField(every.value, { every.value = it }, Modifier.fillMaxWidth().padding(vertical = 6.dp), label = { Text("Cada cuántos días") }, singleLine = true)
            }
        }
    } }
}
