package com.riedel.beyondborders.ui.passport

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Dangerous
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.materialIcon
import androidx.compose.material.icons.materialPath
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.riedel.beyondborders.BeyondBordersApp
import com.riedel.beyondborders.R
import com.riedel.beyondborders.ui.SECTION_TOGGLE_HEIGHT
import com.riedel.beyondborders.ui.SectionToggle
import com.riedel.beyondborders.data.advisory.ADVISORY_SOURCES
import com.riedel.beyondborders.data.advisory.AdvisoryData
import com.riedel.beyondborders.data.advisory.AdvisoryEntry
import com.riedel.beyondborders.data.advisory.Agreement
import com.riedel.beyondborders.data.advisory.agreementOf
import com.riedel.beyondborders.ui.SheetSection
import com.riedel.beyondborders.ui.SheetState
import com.riedel.beyondborders.ui.sheetStateFor
import com.riedel.beyondborders.ui.advisoryFreshness
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/**
 * What the three governments say about one place, side by side: three compact chips (source,
 * level) that are always shown, and the full rows (label, notes, tags) behind a toggle. The chips
 * replace the old always-open rows; the sheet stays short and the rows are one tap away, always
 * closed to start with (a preview note under the chips carries the warning). There is no blended number
 * and no "safe" colour: stance 0 is a neutral grey, the colour only escalates from there, and a
 * source without data is an outlined chip, never a calm one.
 * [showAsOf] adds one "Data as of" line, for the passport list, which has no sheet footer to carry it.
 * Looked up by the place's own ISO code and nothing else, so a territory shows what the data
 * has for that exact code (usually nothing), never its sovereign's rating.
 *
 * Never renders as nothing: while the data is being read the block holds its place, and when it
 * could not be read at all (asset missing or unparsable) it says so, as opposed to a place the
 * data simply does not cover, which says "no data".
 */
@Composable
internal fun AdvisorySection(countryCode: String, modifier: Modifier = Modifier, showAsOf: Boolean = true) {
    val repo = (LocalContext.current.applicationContext as? BeyondBordersApp)?.container?.advisory
    val title = stringResource(R.string.advisory_title)
    if (repo == null) {
        SheetSection(title, SheetState.Unavailable(R.string.sheet_unavailable), modifier) {}
        return
    }
    val version by repo.dataVersion.collectAsState()
    // Starts from the repository's cache so a second expansion does not pop in a frame late, and
    // keeps the old value while a refreshed copy loads, so an open block never blinks out.
    var data by remember(repo) { mutableStateOf<AdvisoryData?>(repo.cached()) }
    // Whether a read has finished, so a failed one is told apart from one still running.
    var settled by remember(repo) { mutableStateOf(data != null) }
    // Only a non-null result replaces the held value: current() is null when nothing could be read.
    LaunchedEffect(repo, version) {
        repo.current()?.let { data = it }
        settled = true
    }
    val advisory = data
    if (advisory == null) {
        val state = if (settled) SheetState.Unavailable(R.string.sheet_unavailable) else SheetState.Loading
        SheetSection(title, state, modifier, loadingHeight = ADVISORY_RESERVED_HEIGHT) {}
        return
    }
    val entries = advisory.forPlace(countryCode)
    val agreement = agreementOf(entries)
    val locale = LocalConfiguration.current.locales[0]
    val asOf = asOfDate(advisory)
    // Soften only, never hide: the content stays and the age note follows it.
    val state = sheetStateFor(
        advisoryFreshness(asOf, LocalDate.now()),
        outdated = R.string.advisory_outdated_soft,
        veryOutdated = R.string.advisory_outdated_strong,
    )
    // Always closed to start with: the chips and the preview note carry the warning, the rows are for
    // the curious. Not persisted; keyed on the place so a sheet reused for the next country does not
    // keep the last one's choice.
    var expanded by remember(countryCode) { mutableStateOf(false) }
    // Which sources have their full text open: per place and source, not persisted. A new set on every
    // toggle, so each tap is a changed value and repeated taps keep working.
    var openText by remember(countryCode) { mutableStateOf(emptySet<String>()) }
    SheetSection(
        title,
        state,
        modifier,
        summary = advisoryHeadline(agreement)?.let { (resId, args) -> stringResource(resId, *args) },
        loadingHeight = ADVISORY_RESERVED_HEIGHT,
    ) {
        AdvisoryChips(advisory, entries)
        // Only while collapsed: the open rows quote every note, so the preview would repeat itself.
        if (!expanded) {
            advisoryPreviewNote(entries)?.let { (key, note) -> AdvisoryPreview(key, note, locale.language) }
        }
        if (advisoryHasDetails(agreement)) {
            AdvisoryToggle(expanded) { expanded = !expanded }
            if (expanded) {
                ADVISORY_SOURCES.forEach { key ->
                    AdvisoryRow(
                        key, advisory.sourceLabels[key] ?: key, entries[key], locale.language,
                        textOpen = key in openText,
                        onToggleText = { openText = if (key in openText) openText - key else openText + key },
                    )
                }
            }
        }
        if (showAsOf) {
            Text(
                stringResource(R.string.advisory_as_of, formatAdvisoryDate(asOf, locale)),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * The day the advisory data is from, for the sheet's one footer; null while it loads, when it
 * could not be read, or when [enabled] is false (the home country has no advisory block).
 */
@Composable
internal fun rememberAdvisoryAsOfDay(enabled: Boolean): LocalDate? {
    val repo = (LocalContext.current.applicationContext as? BeyondBordersApp)?.container?.advisory
    if (!enabled || repo == null) return null
    val version by repo.dataVersion.collectAsState()
    var data by remember(repo) { mutableStateOf<AdvisoryData?>(repo.cached()) }
    LaunchedEffect(repo, version) { repo.current()?.let { data = it } }
    return data?.let(::asOfDate)
}

/**
 * A chip's minimum height: the source line and one level line (the 16 dp line height of
 * `labelMedium` each) between [ADVISORY_CHIP_PADDING_V] above and below, 6 + 16 + 16 + 6. A level
 * word that wraps, or a large font scale, makes all three chips taller together.
 */
private val ADVISORY_CHIP_HEIGHT = 44.dp

private val ADVISORY_CHIP_PADDING_V = 6.dp

/** The toggle's touch target: the 48 dp minimum. */
private val ADVISORY_TOGGLE_HEIGHT = SECTION_TOGGLE_HEIGHT

private val ADVISORY_CHIP_GAP = 4.dp

/**
 * What the collapsed block holds under its title while the data is read: one chip row, the gap
 * and the toggle, 96 dp (44 + 4 + 48), all from the constants above so nothing is measured. The
 * title and the panel padding belong to the section itself. A late arrival with data settles at
 * this height when no level word wraps; a place with no data at all has no toggle, so it settles
 * 52 dp shorter and the sheet does move by that much. A wrapped level word adds one text line
 * (about 16 dp) to the row. The collapsed preview note (see [advisoryPreviewNote]) is full,
 * uncut text of any length, so the settled height varies by its line count and cannot be reserved
 * from constants; the placeholder stays the preview-free height and the sheet may grow by the note.
 */
private val ADVISORY_RESERVED_HEIGHT = ADVISORY_CHIP_HEIGHT + ADVISORY_CHIP_GAP + ADVISORY_TOGGLE_HEIGHT

/** Always three equal cells side by side, whatever the words: a row never wraps into two. */
@Composable
private fun AdvisoryChips(advisory: AdvisoryData, entries: Map<String, AdvisoryEntry>) {
    Row(
        Modifier.fillMaxWidth().height(IntrinsicSize.Max),
        horizontalArrangement = Arrangement.spacedBy(ADVISORY_CHIP_GAP),
    ) {
        ADVISORY_SOURCES.forEach { key ->
            AdvisoryChip(key, advisory.sourceLabels[key] ?: key, entries[key], Modifier.weight(1f).fillMaxHeight())
        }
    }
}

/**
 * Source, icon and short level in one chip: colour is never the only cue. A source without data is
 * outlined with no fill, so it cannot be mistaken for the neutral grey of "no warning". The key and
 * icon sit on the top line and the level word under it, so the longest words fit a third of the row.
 */
@Composable
private fun AdvisoryChip(key: String, source: String, entry: AdvisoryEntry?, modifier: Modifier) {
    val tone = advisoryTone(entry?.stance ?: 0)
    val (container, content) = if (entry == null) {
        Color.Transparent to MaterialTheme.colorScheme.onSurfaceVariant
    } else advisoryColors(tone)
    val level = stringResource(if (entry == null) R.string.advisory_no_data else advisoryChipLabelRes(entry.stance, entry.notes.isNotEmpty(), entry.textOnly))
    val description = stringResource(R.string.advisory_chip_desc, source, level)
    val shape = RoundedCornerShape(8.dp)
    Column(
        modifier
            .heightIn(min = ADVISORY_CHIP_HEIGHT)
            .background(container, shape)
            .border(1.dp, content.copy(alpha = if (entry == null) 0.5f else 0.45f), shape)
            .padding(horizontal = 4.dp, vertical = ADVISORY_CHIP_PADDING_V)
            .semantics(mergeDescendants = true) { contentDescription = description },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Icon(
                if (entry == null) NoDataIcon else advisoryIcon(tone),
                contentDescription = null,
                tint = content,
                modifier = Modifier.size(14.dp),
            )
            Text(
                key,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = content,
            )
        }
        Text(
            level,
            style = MaterialTheme.typography.labelMedium,
            color = content,
            textAlign = TextAlign.Center,
        )
    }
}

/**
 * The first note of the strongest source, shown under the chips while the rows are collapsed, so a
 * regional warning is visible without a tap. Never truncated or ellipsized (no maxLines): the
 * Auswärtiges Amt's terms forbid showing its text cut, so it wraps in full at any font scale.
 * The source key is plain text and only the quoted sentence carries its language tag.
 */
@Composable
private fun AdvisoryPreview(key: String, note: String, appLanguage: String) {
    val quoted = quoteAdvisoryNote(key, note)
    val tag = if (showsGermanOriginalTag(key, appLanguage)) stringResource(R.string.advisory_german_original) else null
    Text(
        buildAnnotatedString {
            // The tag labels the quote and is not part of it: it sits in the app's language, before the quote.
            append(if (tag != null) "$key ($tag): " else "$key: ")
            withStyle(SpanStyle(localeList = sourceLocaleList(key))) { append(quoted) }
        },
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
    )
}

/** The chevron-and-label row that opens the full rows; its state is spoken, not just drawn. */
@Composable
private fun AdvisoryToggle(expanded: Boolean, onToggle: () -> Unit) {
    SectionToggle(
        expanded,
        R.string.advisory_details_show,
        R.string.advisory_details_hide,
        R.string.advisory_state_expanded,
        R.string.advisory_state_collapsed,
        onToggle,
    )
}

@Composable
private fun AdvisoryRow(
    key: String,
    source: String,
    entry: AdvisoryEntry?,
    appLanguage: String,
    textOpen: Boolean,
    onToggleText: () -> Unit,
) {
    val uriHandler = LocalUriHandler.current
    val openLabel = stringResource(R.string.advisory_open_source_for, source)
    // One TalkBack stop per source (name, stance, notes, date). With an entry the whole block is the
    // button that opens the source, so the touch target is the block and no link row adds height.
    // Guarded: a device with no browser must not crash on tap.
    val tap = if (entry == null) Modifier else Modifier.clickable(onClickLabel = openLabel, role = Role.Button) {
        runCatching { uriHandler.openUri(entry.url) }
    }
    // With full text the text block is its own button (expand/collapse), so only the header (name, arrow,
    // pill) opens the source; without it the whole block does, as before.
    val hasText = entry != null && entry.text.isNotEmpty()
    val merged = Modifier.semantics(mergeDescendants = true) {}
    Column(Modifier.fillMaxWidth().padding(top = 8.dp).then(if (hasText) Modifier else tap.then(merged))) {
        Column(if (hasText) tap.then(merged) else Modifier) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                source,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f).padding(end = 8.dp),
            )
            // Decorative: the click label already says what a tap does.
            if (entry != null) {
                Text("\u2197", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.clearAndSetSemantics {})
            }
        }
        if (entry == null) {
            // Absent is not "no warning": the source simply has nothing for this place.
            Text(stringResource(R.string.advisory_no_data), style = MaterialTheme.typography.bodyMedium)
        } else {
        val tone = advisoryTone(entry.stance)
        val (container, content) = advisoryColors(tone)
        val translated = advisoryEntryLabelRes(entry)?.let { stringResource(it) }
        Column(Modifier.semantics(mergeDescendants = true) {}) {
            val pill = RoundedCornerShape(8.dp)
            Row(
                Modifier
                    .background(container, pill)
                    .border(1.dp, content.copy(alpha = 0.45f), pill)
                    .padding(horizontal = 8.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(advisoryIcon(tone), contentDescription = null, tint = content, modifier = Modifier.size(16.dp))
                Text(
                    // The feed's own wording (US always; UK/DE only when no label key is known) is in the
                    // source's language, whatever the app's, so it is tagged for TalkBack's pronunciation.
                    if (translated != null) AnnotatedString(translated) else sourceLanguageText(key, entry.label),
                    style = MaterialTheme.typography.bodyMedium,
                    color = content,
                )
            }
        }
        }
        }
        if (entry == null) return@Column
        // A source's own sentences, quoted as published. The Auswärtiges Amt's are German in every
        // app locale and the US and UK ones English, so each is tagged with its own language for
        // TalkBack's pronunciation. A note is never cut (the app drops one over its length cap rather than cut it), so a sentence
        // wraps in full at any font scale.
        val preview = if (hasText) advisoryPreview(key, entry.text) else null
        if ((entry.notes.isNotEmpty() || preview != null) && showsGermanOriginalTag(key, appLanguage)) {
            Text(
                stringResource(R.string.advisory_german_original),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        // Full text supersedes the quoted notes; an entry without it (or with nothing to preview) keeps today's display.
        if (preview == null) entry.notes.forEach { note ->
            Text(
                sourceLanguageText(key, quoteAdvisoryNote(key, note)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (entry.tags.isNotEmpty() && preview == null) {
            // The tags are the feed's English words inside a localised sentence: only they are tagged.
            val tags = entry.tags.joinToString(", ")
            val line = stringResource(R.string.advisory_tags, tags)
            val at = line.lastIndexOf(tags)
            Text(
                if (at < 0) AnnotatedString(line) else buildAnnotatedString {
                    append(line)
                    addStyle(SpanStyle(localeList = sourceLocaleList(key)), at, at + tags.length)
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (preview != null) AdvisoryText(key, entry.text, preview, textOpen, onToggleText)
    }
}

/** True when opening the text shows more than the closed preview does (a text that fits whole has nothing to open). */
internal fun advisoryCanExpand(sourceKey: String, text: List<String>, preview: String): Boolean =
    advisoryBody(sourceKey, text).joinToString("\n") { if (it.kind == AdvisoryLineKind.ITEM) "\u2022 ${it.text}" else it.text } != preview

/**
 * A source's own text: the [preview] while closed, every line (headings bold, list items bulleted) while open.
 * The text itself is the button (no extra label); the click label is for TalkBack; the pill and arrow above it still open the source.
 */
@Composable
private fun AdvisoryText(key: String, text: List<String>, preview: String, open: Boolean, onToggle: () -> Unit) {
    val more = stringResource(R.string.advisory_text_more)
    val less = stringResource(R.string.advisory_text_less)
    val stateText = stringResource(if (open) R.string.advisory_state_expanded else R.string.advisory_state_collapsed)
    val canExpand = advisoryCanExpand(key, text, preview)
    Column(
        Modifier
            .fillMaxWidth()
            .padding(top = 4.dp)
            .then(
                if (canExpand) Modifier
                    .clickable(onClickLabel = if (open) less else more, role = Role.Button, onClick = onToggle)
                    .semantics { stateDescription = stateText }
                else Modifier,
            ),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (!open) {
            // One Text per line so paragraphs get the same gap as when open.
            preview.split('\n').forEach { line ->
                Text(
                    sourceLanguageText(key, line),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            advisoryBody(key, text).forEach { line ->
                val heading = line.kind == AdvisoryLineKind.HEADING
                Text(
                    sourceLanguageText(key, if (line.kind == AdvisoryLineKind.ITEM) "\u2022 ${line.text}" else line.text),
                    style = if (heading) MaterialTheme.typography.labelLarge else MaterialTheme.typography.bodySmall,
                    fontWeight = if (heading) FontWeight.SemiBold else null,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = if (heading) Modifier.padding(top = 4.dp) else Modifier,
                )
            }
        }
    }
}

internal enum class AdvisoryTone { NEUTRAL, CAUTION, WARNING, DANGER }

/**
 * Colours only escalate; nothing is green, so stance 0 reads as "no flag raised", not "safe".
 * Fixed pairs rather than theme roles: the theme's own roles put stance 0 and 1 on two nearly
 * identical blue-greys in light and made the strongest tone the palest in dark.
 */
@Composable
private fun advisoryColors(tone: AdvisoryTone): Pair<Color, Color> {
    val (container, content) = advisoryPalette(tone, dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f)
    return Color(container) to Color(content)
}

// --- pure functions, unit-testable without Android ---------------------------

/** The language the source publishes in: German for the Auswärtiges Amt, English for the US and UK. */
internal fun sourceLanguageTag(sourceKey: String): String = if (sourceKey == GERMAN_SOURCE) "de" else "en"

private fun sourceLocaleList(sourceKey: String) = LocaleList(sourceLanguageTag(sourceKey))

private fun sourceLanguageText(sourceKey: String, text: String): AnnotatedString =
    buildAnnotatedString { withStyle(SpanStyle(localeList = sourceLocaleList(sourceKey))) { append(text) } }

/** The source key whose notes are German. */
internal const val GERMAN_SOURCE = "DE"

/**
 * Whether the Auswärtiges Amt's German sentences need a "German original" label: only for a reader
 * whose app language is not German. The notes are shown as published (their terms forbid altering
 * them), so the label explains the language instead of a translation.
 */
internal fun showsGermanOriginalTag(sourceKey: String, appLanguage: String): Boolean =
    sourceKey == GERMAN_SOURCE && appLanguage != "de"

/** German sentences in German quotes, English ones in English quotes. */
internal fun quoteAdvisoryNote(sourceKey: String, note: String): String =
    if (sourceKey == GERMAN_SOURCE) "„$note“" else "“$note”"

/**
 * (source key, first note) of the entry with the highest stance that has any notes, ties going to
 * US, UK, DE in that order; null when no entry has notes. Stance 0 qualifies (a German "advised
 * against" sentence sits there). The note is returned exactly as published, never cut.
 */
internal fun advisoryPreviewNote(entries: Map<String, AdvisoryEntry>): Pair<String, String>? {
    var best: Pair<String, AdvisoryEntry>? = null
    for (key in ADVISORY_SOURCES) {
        val e = entries[key] ?: continue
        if (e.notes.isEmpty()) continue
        if (best == null || e.stance > best.second.stance) best = key to e
    }
    return best?.let { (key, e) -> key to e.notes.first() }
}


// --- full text: line kinds and the preview ---------------------------------------------------

internal enum class AdvisoryLineKind { HEADING, ITEM, PARAGRAPH }

/** One carried line with its marker ("# ", "• ") removed. */
internal data class AdvisoryLine(val kind: AdvisoryLineKind, val text: String)

private const val HEADING_MARK = "# "
private const val ITEM_MARK = "• "

internal fun advisoryLines(text: List<String>): List<AdvisoryLine> = text.mapNotNull { raw ->
    when {
        raw.startsWith(HEADING_MARK) -> AdvisoryLine(AdvisoryLineKind.HEADING, raw.removePrefix(HEADING_MARK).trim())
        raw.startsWith(ITEM_MARK) -> AdvisoryLine(AdvisoryLineKind.ITEM, raw.removePrefix(ITEM_MARK).trim())
        else -> AdvisoryLine(AdvisoryLineKind.PARAGRAPH, raw.trim())
    }.takeIf { it.text.isNotEmpty() }
}

/** About how long a preview is before it is cut. */
internal const val ADVISORY_PREVIEW_CHARS = 400

/** A sentence end earlier than this is not taken as the cut ("Dr." or a one-word sentence); the cut then falls on a word. */
private const val ADVISORY_PREVIEW_MIN_CUT = 100

/** The lines worth showing: the German page opens with an unheaded newsletter notice, dropped up to the first heading (a text with no heading is used whole). */
internal fun advisoryBody(sourceKey: String, text: List<String>): List<AdvisoryLine> {
    val lines = advisoryLines(text)
    if (sourceKey != GERMAN_SOURCE) return lines
    val firstHeading = lines.indexOfFirst { it.kind == AdvisoryLineKind.HEADING }
    return if (firstHeading > 0) lines.drop(firstHeading) else lines
}

/**
 * The short text shown under a source's pill, or null when [text] has nothing to preview (the caller then falls
 * back to notes). Rules, in order: the German page opens with an unheaded newsletter notice, so for [GERMAN_SOURCE]
 * everything before the first heading is skipped (a German text with no heading at all is used whole); then
 * consecutive headings are skipped and the first line that is not a heading is the lead. The lines after the lead follow it, one per line, headings included, until the budget is spent. The result is whole when it fits [maxChars]; otherwise it is cut at the last sentence
 * end (or line end) at or before [maxChars], else at the last space, and ends in an ellipsis. List items keep a bullet.
 */
internal fun advisoryPreview(sourceKey: String, text: List<String>, maxChars: Int = ADVISORY_PREVIEW_CHARS): String? {
    val lines = advisoryBody(sourceKey, text)
    var i = 0
    while (i < lines.size && lines[i].kind == AdvisoryLineKind.HEADING) i++
    if (i >= lines.size) return null
    // A page title the next line repeats ("FCDO advises against all travel to X" / "... to X due to ...") adds nothing.
    if (i + 1 < lines.size && lines[i].kind == AdvisoryLineKind.PARAGRAPH &&
        lines[i + 1].text.length > lines[i].text.length && lines[i + 1].text.startsWith(lines[i].text, ignoreCase = true)
    ) i++
    fun shown(l: AdvisoryLine) = if (l.kind == AdvisoryLineKind.ITEM) "• ${l.text}" else l.text
    val out = StringBuilder(shown(lines[i]))
    // Following lines join until the budget is spent, headings included as plain lines (a US page puts its first
    // heading right after the lead), so a short lead still gives a few lines.
    var j = i + 1
    while (j < lines.size && out.length <= maxChars) {
        out.append('\n').append(shown(lines[j]))
        j++
    }
    return cutAtSentence(out.toString(), maxChars)
}

/**
 * True when the period at [dot] closes an abbreviation, not a sentence: a listed one ("St.", "Dr."), or a dotted
 * token ("U.S.") or single initial that a lower-case word or a digit follows ("U.S. citizens"). "...the U.S. The"
 * is a sentence end; so is a dotted token at the very end of the window, where nothing follows to tell.
 */
private fun endsAbbreviation(s: String, dot: Int): Boolean {
    if (s[dot] != '.') return false
    val start = maxOf(s.lastIndexOf(' ', dot), s.lastIndexOf('\n', dot)) + 1
    val token = s.substring(start, dot)
    if (token in ABBREVIATIONS) return true
    if (!(token.length == 1 && token[0].isLetter() || '.' in token)) return false
    val next = s.substring(dot + 1).firstOrNull { !it.isWhitespace() } ?: return false
    return next.isLowerCase() || next.isDigit()
}

private val ABBREVIATIONS = setOf("Dr", "Mr", "Mrs", "Ms", "St", "Mt", "No", "vs", "etc", "bzw", "ca", "Nr")

private fun cutAtSentence(s: String, maxChars: Int): String {
    if (s.length <= maxChars) return s
    // The window includes the character after the limit so a sentence ending exactly at maxChars counts.
    val window = s.substring(0, maxChars + 1)
    val minCut = minOf(ADVISORY_PREVIEW_MIN_CUT, maxChars / 3)
    var cut = -1
    for (k in window.indices) {
        val c = window[k]
        val endsHere = (c == '.' || c == '!' || c == '?') && (k + 1 == window.length || window[k + 1].isWhitespace())
        if (endsHere && k + 1 >= minCut && k + 1 <= maxChars && !endsAbbreviation(window, k)) cut = k + 1
        if (c == '\n' && k >= minCut && k <= maxChars) cut = k
    }
    if (cut < 0) {
        val space = window.lastIndexOf(' ', maxChars)
        cut = if (space > 0) space else maxChars
    }
    return s.substring(0, cut).trimEnd() + "\u2026"
}

/** The rows have something to show only when at least one source has data; all "No data" is not worth a toggle. */
internal fun advisoryHasDetails(a: Agreement): Boolean = a.withData > 0 || a.textOnly > 0

/**
 * The short level wording for a chip, by stance; an unknown stance points at the details rather than guessing.
 * A stance-0 entry that carries notes (a "no formal warning, but advised against" sentence) must not read
 * "No warning" beside its own note, so it points at the details too.
 */
internal fun advisoryChipLabelRes(stance: Int, hasNotes: Boolean = false, textOnly: Boolean = false): Int = when {
    // No level was derived, so stance 0 here is not "no warning": the chip points at the text.
    textOnly -> R.string.advisory_chip_level_text_only
    else -> advisoryStanceLabelRes(stance, hasNotes)
}

private fun advisoryStanceLabelRes(stance: Int, hasNotes: Boolean): Int = when (stance) {
    0 -> if (hasNotes) R.string.advisory_chip_level_unknown else R.string.advisory_chip_level_0
    1 -> R.string.advisory_chip_level_1
    2 -> R.string.advisory_chip_level_2
    3 -> R.string.advisory_chip_level_3
    else -> R.string.advisory_chip_level_unknown
}

/** A plain dash for "no data": the icon sets have no plain one, and every tone icon already means something. */
private val NoDataIcon: ImageVector = materialIcon(name = "NoData") {
    materialPath { moveTo(5f, 11f); horizontalLineTo(19f); verticalLineToRelative(2f); horizontalLineTo(5f); close() }
}

/** A mark per tone besides its colour: outlined info (no flag), filled info, warning triangle, danger octagon. */
internal fun advisoryIcon(tone: AdvisoryTone): ImageVector = when (tone) {
    AdvisoryTone.NEUTRAL -> Icons.Outlined.Info
    AdvisoryTone.CAUTION -> Icons.Filled.Info
    AdvisoryTone.WARNING -> Icons.Filled.Warning
    AdvisoryTone.DANGER -> Icons.Filled.Dangerous
}

/**
 * The agreement line, or null when it should not be shown: with no data at all the "none" line,
 * with at least one source advising against travel the count, and otherwise nothing (the rows speak).
 */
internal fun advisoryHeadline(a: Agreement): Pair<Int, Array<Any>>? = when {
    a.withData == 0 && a.textOnly == 0 -> R.string.advisory_none to emptyArray()
    a.against >= 1 -> R.string.advisory_agreement to arrayOf(a.against, a.withData)
    else -> null
}

/**
 * (badge fill, text) as packed ARGB. Text is at least 4.5:1 on its fill in both themes; in dark the
 * fills get lighter step by step (neutral, amber, dark red, bright red) so the strongest is never the palest,
 * and in light the amber of stance 1 stays clear of the blue-grey of stance 0.
 */
internal fun advisoryPalette(tone: AdvisoryTone, dark: Boolean): Pair<Int, Int> = if (dark) when (tone) {
    AdvisoryTone.NEUTRAL -> 0xFF2E363F.toInt() to 0xFFE2E6EC.toInt()
    AdvisoryTone.CAUTION -> 0xFF574100.toInt() to 0xFFFFEFC2.toInt()
    AdvisoryTone.WARNING -> 0xFF8C1D18.toInt() to 0xFFF9DEDC.toInt()
    AdvisoryTone.DANGER -> 0xFFC62828.toInt() to 0xFFFFFFFF.toInt()
} else when (tone) {
    AdvisoryTone.NEUTRAL -> 0xFFDEE4ED.toInt() to 0xFF131A22.toInt()
    AdvisoryTone.CAUTION -> 0xFFFFE2A0.toInt() to 0xFF3A2A00.toInt()
    AdvisoryTone.WARNING -> 0xFFF9DEDC.toInt() to 0xFF410E0B.toInt()
    AdvisoryTone.DANGER -> 0xFFB3261E.toInt() to 0xFFFFFFFF.toInt()
}

/**
 * The string resource for a pipeline-written label key (tools/advisory/build_advisory.py), or null
 * for a missing or unknown key, in which case the entry's own `label` text is shown. The DE
 * "advised against" label points at the notes, so without any (an over-long note is dropped at parse
 * time while the entry stays) it gets a variant that promises none.
 */
/** The details pill's translated wording for [e], or null to show its own label; a text-only entry always reads "See text". */
internal fun advisoryEntryLabelRes(e: AdvisoryEntry): Int? =
    if (e.textOnly) R.string.advisory_chip_level_text_only else advisoryLabelRes(e.labelKey, e.notes.isNotEmpty())

internal fun advisoryLabelRes(key: String?, hasNotes: Boolean = true): Int? = when (key) {
    "uk_none" -> R.string.advisory_label_uk_none
    "uk_all_whole" -> R.string.advisory_label_uk_all_whole
    "uk_essential_whole" -> R.string.advisory_label_uk_essential_whole
    "uk_all_parts" -> R.string.advisory_label_uk_all_parts
    "uk_essential_parts" -> R.string.advisory_label_uk_essential_parts
    "uk_all_parts_essential_other" -> R.string.advisory_label_uk_all_parts_essential_other
    "de_none" -> R.string.advisory_label_de_none
    "de_advised_against" ->
        if (hasNotes) R.string.advisory_label_de_advised_against else R.string.advisory_label_de_advised_against_no_notes
    "de_partial" -> R.string.advisory_label_de_partial
    "de_warning" -> R.string.advisory_label_de_warning
    "de_text_only" -> R.string.advisory_chip_level_text_only
    else -> null
}

/** The user's own passport codes: first, second, and (in partner mode) the registries the pair's own side is built from. */
internal fun ownPassportCodes(first: String, second: String?, partnerOwn: List<String>?): List<String> =
    listOfNotNull(first, second) + (partnerOwn ?: emptyList())

/** False for the user's own passport country (ISO codes, case-insensitive): a rating of home is not travel advice. */
internal fun showsAdvisory(placeCode: String, ownPassports: Collection<String>): Boolean =
    ownPassports.none { it.equals(placeCode, ignoreCase = true) }

internal fun advisoryTone(stance: Int): AdvisoryTone = when (stance) {
    1 -> AdvisoryTone.CAUTION
    2 -> AdvisoryTone.WARNING
    3 -> AdvisoryTone.DANGER
    else -> AdvisoryTone.NEUTRAL
}

/** The source's `updated` day ("2026-10-02") in the user's locale; an unreadable one is shown as given. */
internal fun formatAdvisoryDate(iso: String, locale: Locale): String = try {
    DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale).format(LocalDate.parse(iso))
} catch (e: Exception) {
    iso
}

internal fun formatAdvisoryDate(day: LocalDate, locale: Locale): String = formatAdvisoryDate(day.toString(), locale)

internal fun asOfDate(data: AdvisoryData): LocalDate =
    data.generatedAt.atZone(ZoneId.systemDefault()).toLocalDate()
