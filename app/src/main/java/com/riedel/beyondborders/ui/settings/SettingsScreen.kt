package com.riedel.beyondborders.ui.settings

import kotlinx.coroutines.delay
import androidx.compose.runtime.LaunchedEffect
import com.riedel.beyondborders.ui.SwitchRow
import com.riedel.beyondborders.ui.NavRow
import com.riedel.beyondborders.ui.InfoDialog
import com.riedel.beyondborders.ui.FeedbackText
import com.riedel.beyondborders.ui.ChoiceRow
import com.riedel.beyondborders.ui.ChoiceDialog
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.HorizontalDivider
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import com.riedel.beyondborders.settings.UnitPreference
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.riedel.beyondborders.data.visa.update.VisaCheckOutcome
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.os.LocaleListCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.riedel.beyondborders.AppContainer
import com.riedel.beyondborders.BuildConfig
import com.riedel.beyondborders.R
import com.riedel.beyondborders.data.backup.TravelBackup
import com.riedel.beyondborders.settings.Denominator
import com.riedel.beyondborders.settings.MapColors
import com.riedel.beyondborders.settings.MapSlot
import com.riedel.beyondborders.settings.PassportSlot
import com.riedel.beyondborders.settings.ThemeMode
import com.riedel.beyondborders.settings.VaccineId
import com.riedel.beyondborders.ui.asString
import com.riedel.beyondborders.ui.openPlayStorePage
import com.riedel.beyondborders.ui.places.localizedName
import com.riedel.beyondborders.ui.theme.LocalIsDarkTheme
import com.riedel.beyondborders.ui.visa.PassportPickerDialog
import com.riedel.beyondborders.widget.TravelWidgetProvider
import java.time.LocalDate
import java.time.ZoneId

/**
 * Settings: how the app looks, and how to get the data out.
 *
 * The theme preference was already wired up and persisted before this screen
 * existed — MainActivity reads it — so this is a control over state that already
 * works.
 */
@Composable
fun SettingsScreen(
    container: AppContainer,
    placeCount: Int,
    unMemberCount: Int,
    placeNames: Map<String, String>,
    passportNames: Map<String, String>,
    englishNames: Map<String, String>,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val viewModel: SettingsViewModel = viewModel(
        factory = SettingsViewModel.factory(
            settings = container.settings,
            places = container.places,
            // The application context's resolver: the ViewModel outlives the
            // activity across a rotation, and holding the activity's would leak it.
            resolver = context.applicationContext.contentResolver,
            snapshot = container.cloudSnapshot,
            visaUpdates = container.visaUpdates,
            advisoryUpdates = container.advisoryUpdates,
            advisory = container.advisory,
            clearDatasets = container::clearDownloadedDatasets,
        ),
    )

    val themeMode by viewModel.themeMode.collectAsStateWithLifecycle()
    val pureBlack by viewModel.pureBlack.collectAsStateWithLifecycle()
    val mapColors by viewModel.mapColors.collectAsStateWithLifecycle()
    val mapBase by viewModel.mapBase.collectAsStateWithLifecycle()
    val denominator by viewModel.denominator.collectAsStateWithLifecycle()
    val hapticsEnabled by viewModel.hapticsEnabled.collectAsStateWithLifecycle()
    val nationality by viewModel.nationality.collectAsStateWithLifecycle()
    val secondNationality by viewModel.secondNationality.collectAsStateWithLifecycle()
    val partnerNationality by viewModel.partnerNationality.collectAsStateWithLifecycle()
    val primaryExpiry by viewModel.primaryExpiry.collectAsStateWithLifecycle()
    val secondExpiry by viewModel.secondExpiry.collectAsStateWithLifecycle()
    val transfer by viewModel.transfer.collectAsStateWithLifecycle()
    val visaCheck by viewModel.visaCheck.collectAsStateWithLifecycle()
    val lastBackupAt by viewModel.lastBackupAt.collectAsStateWithLifecycle()
    val visaAutoUpdate by viewModel.visaAutoUpdate.collectAsStateWithLifecycle()
    val vaccines by viewModel.vaccines.collectAsStateWithLifecycle()
    val unitPreference by viewModel.unitPreference.collectAsStateWithLifecycle()
    val advisoryAsOf by viewModel.advisoryAsOf.collectAsStateWithLifecycle()
    val snapshotAvailable by viewModel.snapshotAvailable.collectAsStateWithLifecycle()
    val reset by viewModel.reset.collectAsStateWithLifecycle()
    val importPreview by viewModel.importPreview.collectAsStateWithLifecycle()

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(TravelBackup.MIME_TYPE)
    ) { uri -> uri?.let(viewModel::export) }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> uri?.let(viewModel::previewImport) }

    Column(
        modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
    ) {
        Text(
            stringResource(R.string.settings_title),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(top = 16.dp, bottom = 8.dp),
        )

        GroupHeader(stringResource(R.string.settings_group_me))
        val expiryEntries = listOfNotNull(
            nationality?.let { Triple(PassportSlot.PRIMARY, it, primaryExpiry) },
            // The same country in both slots is one document, so one row.
            secondNationality?.takeIf { it != nationality }?.let { Triple(PassportSlot.SECOND, it, secondExpiry) },
        )
        Section(
            stringResource(R.string.settings_passport_title),
            stringResource(R.string.settings_passport_detail),
        ) {
            var showNationalityPicker by remember { mutableStateOf(false) }
            NavRow(
                title = stringResource(R.string.settings_passport_title),
                value = nationality?.let { passportNames[it] ?: it } ?: stringResource(R.string.settings_passport_unset),
                onClick = { showNationalityPicker = true },
            )
            if (showNationalityPicker) {
                PassportPickerDialog(
                    names = passportNames,
                    englishNames = englishNames,
                    selected = nationality,
                    onSelect = {
                        viewModel.setNationality(it)
                        showNationalityPicker = false
                    },
                    onDismiss = { showNationalityPicker = false },
                    title = stringResource(R.string.picker_choose_passport),
                    exclude = emptySet(),
                )
            }
            var passportMoreOpen by rememberSaveable { mutableStateOf(false) }
            val extras = passportExtrasCount(nationality, secondNationality, partnerNationality, primaryExpiry, secondExpiry)
            Spacer(Modifier.height(4.dp))
            VaccineHeader(
                title = stringResource(R.string.settings_passport_more),
                summary = if (extras > 0) pluralStringResource(R.plurals.settings_extras_set, extras, extras) else null,
                expanded = passportMoreOpen,
                onToggle = { passportMoreOpen = !passportMoreOpen },
            )
            if (passportMoreOpen) {
                Spacer(Modifier.height(8.dp))
                if (secondNationality == null) {
                    var showSecondPassportPicker by remember { mutableStateOf(false) }
                    NavRow(
                        title = stringResource(R.string.settings_second_passport),
                        value = stringResource(R.string.settings_add_second_passport),
                        onClick = { showSecondPassportPicker = true },
                    )
                    if (showSecondPassportPicker) {
                        PassportPickerDialog(
                            names = passportNames,
                            englishNames = englishNames,
                            selected = null,
                            onSelect = {
                                viewModel.setSecondNationality(it)
                                showSecondPassportPicker = false
                            },
                            onDismiss = { showSecondPassportPicker = false },
                            title = stringResource(R.string.settings_second_passport),
                            exclude = setOfNotNull(nationality),
                        )
                    }
                    Text(
                        stringResource(R.string.settings_dual_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                } else {
                    secondNationality?.let { secondPassport ->
                        var showSecondPassportPicker by remember { mutableStateOf(false) }
                        Spacer(Modifier.height(4.dp))
                        NavRow(
                            title = stringResource(R.string.settings_second_passport),
                            value = passportNames[secondPassport] ?: secondPassport,
                            onClick = { showSecondPassportPicker = true },
                        )
                        if (showSecondPassportPicker) {
                            PassportPickerDialog(
                                names = passportNames,
                                englishNames = englishNames,
                                selected = secondPassport,
                                onSelect = {
                                    viewModel.setSecondNationality(it)
                                    showSecondPassportPicker = false
                                },
                                onDismiss = { showSecondPassportPicker = false },
                                title = stringResource(R.string.settings_second_passport),
                                exclude = setOfNotNull(nationality),
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                        TextButton(onClick = { viewModel.setSecondNationality(null) }) {
                            Text(stringResource(R.string.settings_remove_second_passport))
                        }
                    }
                }
                // The travel partner's passport: a different question from the second passport
                // above (that one makes the answers better, this one compares with someone else's).
                Spacer(Modifier.height(12.dp))
                var showPartnerPicker by remember { mutableStateOf(false) }
                NavRow(
                    title = stringResource(R.string.settings_partner_passport),
                    value = partnerNationality?.let { passportNames[it] ?: it }
                        ?: stringResource(R.string.settings_add_partner_passport),
                    onClick = { showPartnerPicker = true },
                )
                if (showPartnerPicker) {
                    PassportPickerDialog(
                        names = passportNames,
                        englishNames = englishNames,
                        selected = partnerNationality,
                        onSelect = {
                            viewModel.setPartnerNationality(it)
                            showPartnerPicker = false
                        },
                        onDismiss = { showPartnerPicker = false },
                        title = stringResource(R.string.settings_partner_passport),
                        // Your own passports are not a travel partner's.
                        exclude = setOfNotNull(nationality, secondNationality),
                    )
                }
                Text(
                    stringResource(R.string.settings_partner_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
                partnerNationality?.let {
                    TextButton(onClick = { viewModel.setPartnerNationality(null) }) {
                        Text(stringResource(R.string.settings_remove_partner_passport))
                    }
                }
                // Optional expiry dates. Only the date is set here; the warning lives on the Passport tab.
                if (expiryEntries.isNotEmpty()) {
                    // Read once per composition: a screen left open past midnight updates on its next
                    // recomposition, which is accepted.
                    val today = viewModel.todayDate()
                    Spacer(Modifier.height(12.dp))
                    Text(stringResource(R.string.settings_expiry_title), style = MaterialTheme.typography.titleSmall)
                    Text(
                        stringResource(R.string.settings_expiry_hint) + " " + stringResource(R.string.settings_expiry_hint_sheet),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 2.dp, bottom = 8.dp),
                    )
                    expiryEntries.forEach { (slot, code, date) ->
                        // Keyed by slot so an open picker follows its passport.
                        key(slot) {
                            ExpiryRow(
                                passportName = passportNames[code] ?: code,
                                date = date,
                                today = today,
                                onPick = { viewModel.setPassportExpiry(slot, it) },
                            )
                        }
                    }
                }
            }
        }

        Section(
            stringResource(R.string.settings_counting_title),
            stringResource(R.string.settings_counting_detail),
        ) {
            ChoiceRow(
                options = Denominator.entries,
                selected = denominator,
                label = { d ->
                    when (d) {
                        // The counts come from the shared registry, which may not have loaded
                        // yet: a bare label rather than "All 0".
                        Denominator.ALL ->
                            if (placeCount > 0) stringResource(R.string.settings_denominator_all, placeCount)
                            else stringResource(R.string.settings_denominator_all_bare)
                        Denominator.UN_MEMBER ->
                            if (unMemberCount > 0) stringResource(R.string.settings_denominator_un, unMemberCount)
                            else stringResource(R.string.settings_denominator_un_bare)
                        Denominator.INHABITED -> stringResource(R.string.settings_denominator_inhabited)
                    }
                },
                onSelect = viewModel::setDenominator,
            )
        }

        var vaccinesOpen by rememberSaveable { mutableStateOf(false) }
        Section(stringResource(R.string.vaccines_title), null, showTitle = false) {
            VaccineHeader(
                title = stringResource(R.string.vaccines_title),
                summary = stringResource(R.string.vaccines_ticked_count, vaccines.size, VaccineId.entries.size),
                expanded = vaccinesOpen,
                onToggle = { vaccinesOpen = !vaccinesOpen },
            )
            if (vaccinesOpen) {
                Text(
                    stringResource(R.string.vaccines_detail),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp, bottom = 10.dp),
                )
                VaccineId.entries.forEach { id ->
                    VaccineRow(stringResource(vaccineLabelRes(id)), id in vaccines) { viewModel.setVaccine(id, it) }
                }
            }
        }

        GroupHeader(stringResource(R.string.settings_group_look))
        Section(stringResource(R.string.settings_appearance_title), null) {
            ChoiceRow(
                options = ThemeMode.entries,
                selected = themeMode,
                label = { mode ->
                    stringResource(
                        when (mode) {
                            ThemeMode.SYSTEM -> R.string.settings_theme_system
                            ThemeMode.LIGHT -> R.string.settings_theme_light
                            ThemeMode.DARK -> R.string.settings_theme_dark
                        },
                    )
                },
                onSelect = viewModel::setThemeMode,
            )
        }

        Section(stringResource(R.string.settings_language_title), null) {
            // Read at composition: setApplicationLocales recreates the activity, which
            // recomposes this with the new value.
            // MainActivity handles the locale change itself (no recreate, so no black
            // frame), which means nothing else would recompose this: depend on the
            // configuration so the shown choice follows it.
            LocalConfiguration.current
            val language = AppLanguage.fromTags(AppCompatDelegate.getApplicationLocales().toLanguageTags())
            val languageLabel = when (language) {
                AppLanguage.SYSTEM -> stringResource(R.string.settings_language_system)
                AppLanguage.ENGLISH -> "English"
                AppLanguage.GERMAN -> "Deutsch"
                AppLanguage.RUSSIAN -> "Русский"
            }
            var showLanguageMenu by remember { mutableStateOf(false) }
            NavRow(
                title = stringResource(R.string.settings_language_title),
                value = languageLabel,
                onClick = { showLanguageMenu = true },
            )
            if (showLanguageMenu) {
                // Endonyms so each language names itself.
                ChoiceDialog(
                    title = stringResource(R.string.settings_language_title),
                    options = AppLanguage.entries,
                    selected = language,
                    label = { option ->
                        when (option) {
                            AppLanguage.SYSTEM -> stringResource(R.string.settings_language_system)
                            AppLanguage.ENGLISH -> "English"
                            AppLanguage.GERMAN -> "Deutsch"
                            AppLanguage.RUSSIAN -> "Русский"
                        }
                    },
                    onSelect = { option ->
                        showLanguageMenu = false
                        if (option != language) {
                            AppCompatDelegate.setApplicationLocales(
                                if (option == AppLanguage.SYSTEM) LocaleListCompat.getEmptyLocaleList()
                                else LocaleListCompat.forLanguageTags(option.tag),
                            )
                            TravelWidgetProvider.requestUpdate(context.applicationContext)
                        }
                    },
                    onDismiss = { showLanguageMenu = false },
                )
            }
        }

        Section(
            stringResource(R.string.settings_colours_title),
            // The swap is stated up front because it is the one thing about this
            // control that would otherwise look like a bug.
            stringResource(R.string.settings_colours_detail),
        ) {
            HueRow(stringResource(R.string.settings_status_been), mapColors.visited) { viewModel.setMapHue(MapSlot.VISITED, it) }
            HueRow(stringResource(R.string.settings_status_lived), mapColors.lived) { viewModel.setMapHue(MapSlot.LIVED, it) }
            HueRow(stringResource(R.string.settings_status_want), mapColors.wishlist) { viewModel.setMapHue(MapSlot.WISHLIST, it) }
            // Hidden at the default, where it would be a button that does nothing.
            if (mapColors != MapColors.DEFAULT) {
                TextButton(onClick = viewModel::resetMapColors) { Text(stringResource(R.string.settings_colours_reset)) }
            }
        }

        var advancedOpen by rememberSaveable { mutableStateOf(false) }
        val advancedChanged = advancedChangedCount(hapticsEnabled, pureBlack, unitPreference, mapBase)
        Section(stringResource(R.string.settings_advanced_title), null, showTitle = false) {
            VaccineHeader(
                title = stringResource(R.string.settings_advanced_title),
                summary = advancedChanged.takeIf { it > 0 }
                    ?.let { pluralStringResource(R.plurals.settings_extras_set, it, it) },
                expanded = advancedOpen,
                onToggle = { advancedOpen = !advancedOpen },
            )
            if (advancedOpen) {
                Spacer(Modifier.height(8.dp))
                SwitchRow(
                    label = stringResource(R.string.settings_haptics_toggle),
                    checked = hapticsEnabled,
                    onChange = viewModel::setHapticsEnabled,
                )
                if (LocalIsDarkTheme.current) {
                    Spacer(Modifier.height(16.dp))
                    SwitchRow(
                        label = stringResource(R.string.settings_pure_black),
                        detail = stringResource(R.string.settings_pure_black_detail),
                        checked = pureBlack,
                        onChange = viewModel::setPureBlack,
                    )
                }
                Spacer(Modifier.height(16.dp))
                Text(stringResource(R.string.settings_units_title), style = MaterialTheme.typography.titleSmall)
                Text(
                    stringResource(R.string.settings_units_detail),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp, bottom = 8.dp),
                )
                ChoiceRow(
                    options = UnitPreference.entries,
                    selected = unitPreference,
                    label = { pref ->
                        stringResource(
                            when (pref) {
                                UnitPreference.AUTOMATIC -> R.string.settings_units_automatic
                                UnitPreference.METRIC -> R.string.settings_units_metric
                                UnitPreference.IMPERIAL -> R.string.settings_units_imperial
                            },
                        )
                    },
                    onSelect = viewModel::setUnitPreference,
                )
                Spacer(Modifier.height(16.dp))
                Text(stringResource(R.string.settings_background_title), style = MaterialTheme.typography.titleSmall)
                Text(
                    stringResource(R.string.settings_background_detail),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp, bottom = 8.dp),
                )
                BaseRow(mapBase, viewModel::setMapBase)
            }
        }

        GroupHeader(stringResource(R.string.settings_group_data))
        Section(stringResource(R.string.settings_visa_title), stringResource(R.string.settings_visa_detail)) {
            SwitchRow(
                label = stringResource(R.string.settings_visa_auto),
                checked = visaAutoUpdate,
                onChange = viewModel::setVisaAutoUpdate,
            )
            val visaLocale = LocalConfiguration.current.locales[0]
            val advisoryAsOfMillis = advisoryAsOf
            val advisoryAsOfDate = formatLastBackup(advisoryAsOfMillis, ZoneId.systemDefault(), visaLocale)
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // The date of the data in use, not of the last check: a check that found nothing newer
                // leaves it unchanged, and that is exactly what the user wants to be able to see.
                // Always composed so the button stays on the right when there is no date.
                if (advisoryAsOfDate != null && advisoryAsOfMillis != null) {
                    Text(
                        stringResource(
                            advisoryDateLineRes(advisoryAsOfMillis, LocalDate.now(), ZoneId.systemDefault()),
                            advisoryAsOfDate,
                        ),
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    Spacer(Modifier.weight(1f))
                }
                // The switch above governs only the weekly job; a tap here always checks.
                TextButton(enabled = visaCheck !is VisaCheckState.Running, onClick = viewModel::checkVisaNow) {
                    if (visaCheck is VisaCheckState.Running) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.settings_visa_checking))
                    } else {
                        Text(stringResource(R.string.settings_visa_check_now))
                    }
                }
            }
            (visaCheck as? VisaCheckState.Done)?.let { done ->
                // A good result fades after a few seconds; a failure stays until the next try.
                LaunchedEffect(done) {
                    if (shouldAutoClearCheck(done)) {
                        delay(VISA_RESULT_VISIBLE_MS)
                        viewModel.clearVisaResult()
                    }
                }
                val lines = checkLines(done)
                if (lines.allCurrent) {
                    FeedbackText(
                        message = stringResource(R.string.settings_check_result_all_current),
                        isError = false,
                        topPadding = 4.dp,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                if (lines.showVisa) {
                    val failed = done.outcome is VisaCheckOutcome.Offline || done.outcome is VisaCheckOutcome.Unavailable
                    FeedbackText(
                        message = stringResource(
                            when (done.outcome) {
                                is VisaCheckOutcome.UpToDate -> R.string.settings_visa_result_current
                                is VisaCheckOutcome.Updated -> R.string.settings_visa_result_updated
                                is VisaCheckOutcome.Offline -> R.string.settings_visa_result_offline
                                is VisaCheckOutcome.Unavailable -> R.string.settings_visa_result_unavailable
                            }
                        ),
                        isError = failed,
                        topPadding = 4.dp,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                if (lines.showAdvisory) {
                    FeedbackText(
                        message = stringResource(advisoryResultText(done.advisory)),
                        isError = advisoryCheckFailed(done.advisory),
                        topPadding = 2.dp,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }

        Section(stringResource(R.string.settings_data_title), null) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(
                    onClick = { exportLauncher.launch(viewModel.suggestedFileName()) },
                    enabled = transfer !is TransferState.Busy,
                ) { Text(stringResource(R.string.settings_export)) }
                OutlinedButton(
                    // Not filtered to application/json: providers hand .json files
                    // over as octet-stream often enough that a strict filter hides
                    // the file the user is looking straight at. Anything that is not
                    // a backup is rejected by TravelBackup.decode with a reason.
                    onClick = { importLauncher.launch(arrayOf("*/*")) },
                    enabled = transfer !is TransferState.Busy,
                ) { Text(stringResource(R.string.settings_import)) }
            }
            Text(
                stringResource(R.string.settings_data_detail),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
            val locale = LocalConfiguration.current.locales[0]
            val lastBackupDate = formatLastBackup(lastBackupAt, ZoneId.systemDefault(), locale)
            Text(
                if (lastBackupDate == null) stringResource(R.string.settings_last_backup_never)
                else stringResource(R.string.settings_last_backup, lastBackupDate),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )

            if (snapshotAvailable) {
                OutlinedButton(
                    onClick = viewModel::previewSnapshotRestore,
                    enabled = transfer !is TransferState.Busy,
                    modifier = Modifier.padding(top = 12.dp),
                ) { Text(stringResource(R.string.settings_restore_button)) }
                Text(
                    stringResource(R.string.settings_restore_detail),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }

            when (val state = transfer) {
                TransferState.Idle -> Unit
                TransferState.Busy -> LinearProgressIndicator(
                    Modifier.fillMaxWidth().padding(top = 12.dp)
                )
                is TransferState.Done -> FeedbackText(state.message.asString(), isError = false, onDismiss = viewModel::dismissTransfer)
                is TransferState.Failed -> FeedbackText(state.message.asString(), isError = true, onDismiss = viewModel::dismissTransfer)
            }

            // Picking a file only plans; nothing is written until this is confirmed.
            // Dismissing — including the back gesture, which onDismissRequest also
            // catches — leaves the database exactly as it was.
            importPreview?.let { preview ->
                AlertDialog(
                    onDismissRequest = viewModel::dismissImportPreview,
                    title = { Text(stringResource(R.string.settings_import_title)) },
                    text = { ImportPreviewSummary(preview.plan, preview.sampleCodes.map { localizedName(it, placeNames, passportNames) }) },
                    confirmButton = {
                        TextButton(onClick = viewModel::confirmImportPreview) {
                            Text(stringResource(R.string.settings_import))
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = viewModel::dismissImportPreview) {
                            Text(stringResource(R.string.settings_cancel))
                        }
                    },
                )
            }
        }

        Section(
            stringResource(R.string.settings_danger_title),
            stringResource(R.string.settings_danger_detail),
            // Restrained rather than a full errorContainer fill, which would shout on
            // a screen visited for ordinary reasons too: a container tone distinct
            // from the neutral sections, plus a border/title/button that are
            // unambiguously error-coloured.
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            titleColor = MaterialTheme.colorScheme.error,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.error),
        ) {
            var showConfirm by remember { mutableStateOf(false) }
            OutlinedButton(
                onClick = { showConfirm = true },
                enabled = reset !is TransferState.Busy,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.error),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
            ) { Text(stringResource(R.string.settings_delete_everything)) }

            when (val state = reset) {
                TransferState.Idle -> Unit
                TransferState.Busy -> LinearProgressIndicator(
                    Modifier.fillMaxWidth().padding(top = 12.dp)
                )
                is TransferState.Done -> FeedbackText(state.message.asString(), isError = false, onDismiss = viewModel::dismissReset)
                is TransferState.Failed -> FeedbackText(state.message.asString(), isError = true, onDismiss = viewModel::dismissReset)
            }

            if (showConfirm) {
                AlertDialog(
                    onDismissRequest = { showConfirm = false },
                    title = { Text(stringResource(R.string.settings_delete_confirm_title)) },
                    text = {
                        Text(stringResource(R.string.settings_delete_confirm_body))
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            showConfirm = false
                            viewModel.deleteEverything()
                        }) { Text(stringResource(R.string.settings_delete), color = MaterialTheme.colorScheme.error) }
                    },
                    dismissButton = {
                        TextButton(onClick = { showConfirm = false }) { Text(stringResource(R.string.settings_cancel)) }
                    },
                )
            }
        }

        GroupHeader(stringResource(R.string.settings_about_title))
        Section("", null, showTitle = false) {
            Text(
                stringResource(R.string.settings_about_version, BuildConfig.VERSION_NAME),
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                stringResource(R.string.settings_about_open_source),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
            // Pulled left by the button's 12dp content padding so the text lines up with the rows below.
            RepoLink(Modifier.offset(x = (-12).dp))
            var showDataInfo by remember { mutableStateOf(false) }
            var showMapInfo by remember { mutableStateOf(false) }
            var showBackupInfo by remember { mutableStateOf(false) }
            var showLicences by remember { mutableStateOf(false) }
            var showDataStatus by remember { mutableStateOf(false) }
            NavRow(
                title = stringResource(R.string.settings_about_data_title),
                onClick = { showDataInfo = true },
            )
            HorizontalDivider()
            NavRow(
                title = stringResource(R.string.settings_about_map_title),
                onClick = { showMapInfo = true },
            )
            HorizontalDivider()
            NavRow(
                title = stringResource(R.string.data_status_title),
                onClick = { showDataStatus = true },
            )
            HorizontalDivider()
            NavRow(
                title = stringResource(R.string.settings_licences_button),
                onClick = { showLicences = true },
            )
            HorizontalDivider()
            NavRow(
                title = stringResource(R.string.settings_about_backup_title),
                onClick = { showBackupInfo = true },
            )
            HorizontalDivider()
            ReportProblemLink()
            HorizontalDivider()
            PrivacyPolicyLink()
            HorizontalDivider()
            val playContext = LocalContext.current
            NavRow(
                title = stringResource(R.string.settings_rate_play),
                onClick = { openPlayStorePage(playContext) },
            )
            if (showDataInfo) {
                InfoDialog(
                    title = stringResource(R.string.settings_about_data_title),
                    body = stringResource(R.string.settings_about_disclaimer),
                    onDismiss = { showDataInfo = false },
                )
            }
            if (showMapInfo) {
                InfoDialog(
                    title = stringResource(R.string.settings_about_map_title),
                    body = stringResource(R.string.settings_about_map),
                    onDismiss = { showMapInfo = false },
                )
            }
            if (showBackupInfo) {
                InfoDialog(
                    title = stringResource(R.string.settings_about_backup_title),
                    body = stringResource(R.string.settings_about_backup),
                    onDismiss = { showBackupInfo = false },
                )
            }
            if (showLicences) LicencesDialog(onDismiss = { showLicences = false })
            if (showDataStatus) DataStatusDialog(container, onDismiss = { showDataStatus = false })
        }
    }
}
