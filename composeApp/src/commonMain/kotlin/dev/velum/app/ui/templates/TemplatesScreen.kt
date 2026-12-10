package dev.velum.app.ui.templates

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.velum.app.di.AppContainer
import dev.velum.core.data.UserContentIds
import dev.velum.app.i18n.LocalStrings
import dev.velum.app.i18n.countText
import dev.velum.app.platform.rememberJsonFileImporter
import dev.velum.app.ui.brand.VelumBrandIcons
import dev.velum.app.ui.components.BlackButton
import dev.velum.app.ui.components.DisplayTitle
import dev.velum.app.ui.components.EmptyState
import dev.velum.app.ui.components.ModePill
import dev.velum.app.ui.components.OutlineActionButton
import dev.velum.app.ui.components.OutlineButton
import dev.velum.app.ui.components.SearchSheet
import dev.velum.app.ui.components.SuggestionChip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import dev.velum.app.ui.theme.VelumAccentSubtle
import dev.velum.app.ui.theme.VelumBg
import dev.velum.app.ui.theme.VelumBlack
import dev.velum.app.ui.theme.VelumDestructive
import dev.velum.app.ui.theme.VelumDivider
import dev.velum.app.ui.theme.VelumInk
import dev.velum.app.ui.theme.VelumInkSecondary
import dev.velum.app.ui.theme.VelumOnBlack
import dev.velum.app.ui.theme.VelumPositive
import dev.velum.app.ui.theme.VelumShapes
import dev.velum.app.ui.theme.VelumSurface
import dev.velum.core.db.Template
import dev.velum.core.templates.BuiltinTemplateCatalog
import dev.velum.core.templates.DiscoverFacets
import dev.velum.core.templates.DiscoverFilter
import dev.velum.core.templates.DiscoverTier
import dev.velum.core.templates.TemplateJsonImporter
import dev.velum.core.templates.TemplateTagVocabulary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.random.Random

@Composable
fun TemplatesScreen(
    container: AppContainer,
    onBack: () -> Unit,
    onOpenTemplate: (String) -> Unit,
) = TemplatesScreen(container, onBack, onOpenTemplate, remember(container) { container.repository.discoverQueries() })

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun TemplatesScreen(
    container: AppContainer,
    onBack: () -> Unit,
    onOpenTemplate: (String) -> Unit,
    queries: DiscoverQueries,
) {
    val strings = LocalStrings.current
    val templateChanges = remember(container) { container.repository.observeTemplateChanges() }
    // null until the flow delivers its first value: loading before that would run every query twice (tick 0, then 1).
    val templateTickOrNull by templateChanges.collectAsState(null as Long?)
    val tickReady = templateTickOrNull != null
    val templateTick = templateTickOrNull ?: 0L
    var tab by remember { mutableStateOf(1) } // 0 my space, 1 discover
    /** Discover tier: true = Featured builtins, false = All builtins. */
    var discoverFeaturedOnly by remember { mutableStateOf(true) }
    var showTypeCreate by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var showSearch by remember { mutableStateOf(false) }
    var selectedCategory by remember { mutableStateOf<String?>(null) }
    var selectedTags by remember { mutableStateOf(setOf<String>()) }
    var tagQuery by remember { mutableStateOf("") }
    var selectedLang by remember { mutableStateOf<String?>(null) }
    var draftName by remember { mutableStateOf("") }
    var draftPrompt by remember { mutableStateOf("") }
    var draftDesc by remember { mutableStateOf("") }
    var draftCategory by remember { mutableStateOf("mine") }
    var draftSetAsDefault by remember { mutableStateOf(false) }
    var draftProfileId by remember { mutableStateOf<String?>(null) }
    val providerSettings by container.settingsRepository.settings.collectAsState()
    var importStatus by remember { mutableStateOf<String?>(null) }
    var fullImportRunning by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val languageTag = strings.localeTag

    LaunchedEffect(tab, discoverFeaturedOnly) {
        if (tab != 1 || discoverFeaturedOnly) return@LaunchedEffect
        runFullCatalogImport(
            import = { container.repository.ensureFullTemplatesImported() },
            onRunning = { fullImportRunning = it },
            onFailed = { importStatus = strings.templatesImportFailed },
        )
    }
    val importJson = rememberJsonFileImporter { jsonText ->
        scope.launch {
            runCatching {
                val specs = TemplateJsonImporter.parse(jsonText)
                specs.forEachIndexed { index, spec ->
                    container.repository.upsertTemplate(
                        id = TemplateJsonImporter.stableId(spec, index),
                        name = spec.name,
                        category = (spec.categoryId ?: spec.category).lowercase(),
                        description = spec.description,
                        author = spec.author,
                        systemPrompt = spec.resolvedPrompt(),
                        builtin = false,
                    )
                }
                importStatus = countText(specs.size, strings.templatesImportOkFormatOne, strings.templatesImportOkFormat)
            }.onFailure {
                if (it is kotlinx.coroutines.CancellationException) throw it
                importStatus = strings.templatesImportFailed
            }
        }
    }

    val tier = when {
        tab == 0 -> DiscoverTier.Mine
        discoverFeaturedOnly -> DiscoverTier.Featured
        else -> DiscoverTier.All
    }
    // Facet values come from catalog metadata for the current tier + search (+ category for tags/langs).
    // `loadedFacets` stays null until a load succeeds; a failed load keeps the previous facets and never prunes.
    // One state object, written once per load: the facets and the search they were loaded for must never be
    // observed out of step (a recomposition between two separate writes pruned a selection against new facets while
    // the old blank search still allowed pruning). Only a blank-search load may prune selections (#102).
    var loadedFacets by remember { mutableStateOf<LoadedFacets?>(null) }
    val facets = loadedFacets?.facets ?: NoFacets
    // Debounced so each keystroke does not re-run the facet and page queries.
    var debouncedQuery by remember { mutableStateOf(searchQuery) }
    LaunchedEffect(searchQuery) {
        // Clearing the search applies at once; only typing is debounced.
        delay(searchApplyDelayMs(searchQuery, debouncedQuery))
        debouncedQuery = searchQuery
    }
    // True while a facets reload is in flight: the chip rows may reflow when it lands, so they are not tappable
    // until then (a tap aimed at the old layout would otherwise hit a neighbouring chip).
    var facetsLoading by remember { mutableStateOf(false) }
    LaunchedEffect(tier, debouncedQuery, selectedCategory, templateTick, tickReady) {
        if (!tickReady) return@LaunchedEffect
        facetsLoading = true
        try {
            loadedFacets = loadFacets(queries, DiscoverFilter(tier, debouncedQuery, selectedCategory))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Keep the previous facets (and the user's selections) on failure.
        }
        facetsLoading = false
    }
    val canPrune = tab == 1 && loadedFacets?.search?.isBlank() == true
    // The selected category stays listed even when the current search has no hit in it (#102).
    val categoryTabs = remember(facets, selectedCategory) {
        val categories = facets.categories.let { c -> if (selectedCategory != null && selectedCategory !in c) c + selectedCategory!! else c }
        BuiltinTemplateCatalog.CategoryOrder.filter { it in categories } +
            categories.filter { it !in BuiltinTemplateCatalog.CategoryOrder && it != "mine" }
    }
    // Alphabetical by what the user reads, not by slug.
    val availableTags = remember(facets, languageTag) {
        facets.tags.sortedBy { TemplateTagVocabulary.label(it, languageTag).lowercase() }
    }
    val availableLangs = facets.langs
    LaunchedEffect(facets, selectedCategory, canPrune) {
        val kept = pruneSelection(selectedCategory, facets.categories, canPrune)
        if (kept != selectedCategory) selectedCategory = kept
    }
    LaunchedEffect(availableTags, selectedTags, canPrune) {
        val kept = pruneSelection(selectedTags, availableTags, canPrune)
        if (kept != selectedTags) selectedTags = kept
    }
    LaunchedEffect(availableLangs, selectedLang, canPrune) {
        val kept = pruneSelection(selectedLang, availableLangs, canPrune)
        if (kept != selectedLang) selectedLang = kept
    }
    val filter = DiscoverFilter(
        tier = tier,
        search = debouncedQuery,
        category = selectedCategory.takeIf { tab == 1 },
        tags = if (tab == 1) selectedTags else emptySet(),
        lang = selectedLang.takeIf { tab == 1 },
    )
    // Any filter/tier/search/catalog change resets paging to the first page.
    var pages by remember(filter, templateTick) { mutableStateOf(1) }
    // null = nothing loaded yet for this filter (no empty-state flash, no stale rows).
    var shown by remember { mutableStateOf<List<Template>?>(null) }
    var shownFilter by remember { mutableStateOf<DiscoverFilter?>(null) }
    // Catalog tick the rows were loaded at; the paging sentinel stays off while they are older than the catalog.
    var shownTick by remember { mutableStateOf(-1L) }
    var totalMatches by remember { mutableStateOf(0L) }
    var loadFailed by remember { mutableStateOf(false) }
    // Bumped by the retry button after a failed load.
    var retryTick by remember { mutableStateOf(0) }
    LaunchedEffect(filter, pages, templateTick, retryTick, tickReady) {
        if (!tickReady) return@LaunchedEffect
        // Snapshot before the first suspension: the tick may move while the queries run.
        val loadTick = templateTick
        // A different filter must not keep the previous filter's rows (or its paging sentinel) on screen.
        if (shownFilter != filter) {
            shown = null
            // The previous filter's failure must not hide this filter's spinner.
            loadFailed = false
        }
        try {
            val current = shown.orEmpty()
            val offset = if (pages == 1) 0 else current.size
            val limit = reloadLimit(pages, if (shownFilter == filter) current.size else 0, PAGE_SIZE)
            val rows = queries.page(filter, limit, offset)
            val total = queries.count(filter)
            shown = if (pages == 1) rows else appendPage(current, rows)
            shownFilter = filter
            shownTick = loadTick
            totalMatches = total
            loadFailed = false
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // A failed later page keeps the rows already loaded for this filter; anything else must not
            // keep the previous filter's rows on screen.
            if (pages == 1 || shownFilter != filter) {
                shown = emptyList()
                shownFilter = filter
                shownTick = loadTick
                totalMatches = 0
            }
            loadFailed = true
        }
    }
    // Rows from another filter are never visible, even for the frame before the effect clears them.
    val visible = shown.takeIf { shownFilter == filter }
    val rows = visible.orEmpty()
    // Weekly ranking uses Featured builtins only.
    var ranking by remember { mutableStateOf<List<Template>>(emptyList()) }
    LaunchedEffect(templateTick, tickReady) {
        if (!tickReady) return@LaunchedEffect
        ranking = try {
            queries.page(DiscoverFilter(DiscoverTier.Featured), 5, 0)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            emptyList()
        }
    }
    // Every optional block of the grid, fixed for this composition. The grid scope below reads only these plain
    // values: state read inside it could change between the grid's reads of the item count (#202).
    val rankingNow = ranking
    val plan = discoverGridPlan(
        discoverTab = tab == 1,
        featuredOnly = discoverFeaturedOnly,
        hasRanking = rankingNow.isNotEmpty(),
        searchBlank = searchQuery.isBlank(),
        noFacetSelected = selectedCategory == null && selectedTags.isEmpty() && selectedLang == null,
        shown = visible,
        fullImportRunning = fullImportRunning,
        loadFailed = loadFailed,
        shownTick = shownTick,
        currentTick = templateTick,
        loadedTarget = PAGE_SIZE * pages,
        totalMatches = totalMatches,
    )
    fun clearFilters() {
        selectedCategory = null
        selectedTags = emptySet()
        selectedLang = null
    }

    Column(Modifier.fillMaxSize().background(VelumBg)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.AutoMirrored.Outlined.ArrowBack,
                contentDescription = strings.ux.back,
                modifier = Modifier
                    .size(48.dp)
                    .clickable(role = Role.Button, onClick = onBack)
                    .padding(12.dp),
                tint = VelumInk,
            )
            Spacer(Modifier.weight(1f))
            Box(
                Modifier.size(48.dp).clickable(role = Role.Button) { showSearch = true },
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Outlined.Search, strings.search, tint = VelumInk, modifier = Modifier.size(22.dp))
            }
            Spacer(Modifier.width(12.dp))
            Text(
                strings.templatesImportJson,
                color = VelumInk,
                fontWeight = FontWeight.SemiBold,
                fontSize = 13.sp,
                modifier = Modifier.clickable(onClick = importJson).padding(horizontal = 4.dp),
            )
            Spacer(Modifier.width(12.dp))
            Row(
                Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(VelumBlack)
                    .clickable { showTypeCreate = true }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Outlined.Edit, null, tint = VelumOnBlack, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(strings.create, color = VelumOnBlack, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            }
            Spacer(Modifier.width(8.dp))
        }
        val statusLine = when {
            fullImportRunning -> strings.templatesImportingFull
            loadFailed -> strings.ux.genericError
            else -> importStatus
        }
        statusLine?.let { status ->
            Text(
                status,
                color = VelumInkSecondary,
                fontSize = 12.sp,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
            )
        }
        Row(Modifier.padding(horizontal = 20.dp)) {
            Tab(strings.mySpace, tab == 0) { tab = 0 }
            Spacer(Modifier.width(24.dp))
            Tab(strings.discover, tab == 1) { tab = 1 }
        }
        Spacer(Modifier.height(8.dp))

        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            modifier = Modifier.weight(1f).fillMaxWidth().testTag("templates:grid"),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Filter rows scroll with the results so short screens / the keyboard never squeeze the grid to 0 height.
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column {
                    if (tab == 1) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            CategoryChip(
                                label = strings.templatesFeatured,
                                selected = discoverFeaturedOnly,
                                testTag = "tier:featured",
                            ) { discoverFeaturedOnly = true }
                            CategoryChip(
                                label = strings.templatesAll,
                                selected = !discoverFeaturedOnly,
                                testTag = "tier:all",
                            ) { discoverFeaturedOnly = false }
                        }
                    }

                    if (tab == 1 && categoryTabs.isNotEmpty()) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            CategoryChip(
                                label = strings.templatesAll,
                                selected = selectedCategory == null,
                                testTag = "category:all",
                                enabled = !facetsLoading,
                            ) { selectedCategory = null }
                            categoryTabs.forEach { cat ->
                                CategoryChip(
                                    label = BuiltinTemplateCatalog.categoryLabel(cat, languageTag),
                                    selected = selectedCategory == cat,
                                    testTag = "category:$cat",
                                    enabled = !facetsLoading,
                                ) { selectedCategory = cat }
                            }
                        }
                    }

                    if (tab == 1 && availableTags.isNotEmpty()) {
                        Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                            Text(
                                strings.templateTags,
                                modifier = Modifier.semantics { heading() },
                                color = VelumInkSecondary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            BasicTextField(
                                value = tagQuery,
                                onValueChange = { tagQuery = it },
                                singleLine = true,
                                textStyle = TextStyle(color = VelumInk, fontSize = 14.sp),
                                modifier = Modifier.fillMaxWidth()
                                    .testTag("tags:search")
                                    .semantics { contentDescription = strings.added.searchTags }
                                    .border(1.dp, VelumDivider, RoundedCornerShape(10.dp))
                                    .padding(10.dp),
                                decorationBox = { inner ->
                                    if (tagQuery.isEmpty()) Text(strings.added.searchTags, color = VelumInkSecondary)
                                    inner()
                                },
                            )
                            if (tagQuery.isNotEmpty()) {
                                CategoryChip(strings.clearSearch, false, "tags:clear") { tagQuery = "" }
                            }
                            val matchingTags = availableTags.filter {
                                TemplateTagVocabulary.label(it, languageTag).contains(tagQuery.trim(), ignoreCase = true)
                            }
                            Column(Modifier.fillMaxWidth().heightIn(max = 180.dp).verticalScroll(rememberScrollState())) {
                                if (matchingTags.isEmpty()) {
                                    Text(strings.added.noMatchingTags, Modifier.testTag("tags:empty").padding(10.dp), color = VelumInkSecondary)
                                }
                                matchingTags.forEach { tag ->
                                    CategoryChip(
                                        label = TemplateTagVocabulary.label(tag, languageTag),
                                        selected = tag in selectedTags,
                                        testTag = "tag:$tag",
                                        enabled = !facetsLoading,
                                    ) {
                                        selectedTags = if (tag in selectedTags) selectedTags - tag else selectedTags + tag
                                    }
                                }
                            }
                        }
                    }

                    if (tab == 1 && availableLangs.isNotEmpty()) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                strings.templateLangFilter,
                                color = VelumInkSecondary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            CategoryChip(
                                label = strings.templatesAll,
                                selected = selectedLang == null,
                                testTag = "lang:all",
                                enabled = !facetsLoading,
                            ) { selectedLang = null }
                            availableLangs.forEach { lang ->
                                CategoryChip(
                                    label = templateLangLabel(lang, languageTag),
                                    selected = selectedLang == lang,
                                    testTag = "lang:$lang",
                                    enabled = !facetsLoading,
                                ) { selectedLang = lang }
                            }
                        }
                    }

                    if (tab == 1 && filter.hasFacetSelection) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                strings.templatesActiveFilters,
                                color = VelumInkSecondary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            val removeFormat = strings.templatesRemoveFilterFormat
                            selectedCategory?.let { cat ->
                                val label = BuiltinTemplateCatalog.categoryLabel(cat, languageTag)
                                ActiveFilterChip(label, removeFormat.replace("%s", label), "active:category") { selectedCategory = null }
                            }
                            selectedTags.sorted().forEach { tag ->
                                val label = TemplateTagVocabulary.label(tag, languageTag)
                                ActiveFilterChip(label, removeFormat.replace("%s", label), "active:tag:$tag") { selectedTags = selectedTags - tag }
                            }
                            selectedLang?.let { lang ->
                                val label = templateLangLabel(lang, languageTag)
                                ActiveFilterChip(label, removeFormat.replace("%s", label), "active:lang") { selectedLang = null }
                            }
                            CategoryChip(label = strings.templatesClearFilters, selected = false, testTag = "filters:clear") { clearFilters() }
                        }
                    }

                }
            }
            if (plan.showRanking) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Column {
                        DisplayTitle(strings.weeklyRanking)
                        Spacer(Modifier.height(12.dp))
                        Row(
                            Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            rankingNow.forEachIndexed { index, tpl ->
                                RankingCard(tpl, index + 1, languageTag) { onOpenTemplate(tpl.id) }
                            }
                        }
                        Spacer(Modifier.height(16.dp))
                        DisplayTitle(strings.categories)
                    }
                }
            }
            if (plan.showLoading) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Box(Modifier.fillMaxWidth().padding(vertical = 48.dp).testTag("templates:loading"), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                }
            }
            if (plan.showEmpty) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Box(
                        Modifier.fillMaxWidth().padding(vertical = 48.dp).testTag("templates:empty"),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (filter.hasFacetSelection) {
                            EmptyState(
                                title = strings.templatesEmptyTitle,
                                subtitle = strings.templatesNoMatchHint,
                                actionLabel = strings.templatesClearFilters,
                                onAction = { clearFilters() },
                            )
                        } else {
                            EmptyState(
                                title = strings.templatesEmptyTitle,
                                subtitle = strings.templatesEmptyHint,
                                actionLabel = if (tab == 0) strings.createTemplate else null,
                                onAction = if (tab == 0) ({ showTypeCreate = true }) else null,
                            )
                        }
                    }
                }
            }
            items(rows, key = { it.id }) { tpl ->
                TemplateGridCard(
                    name = templateDisplayName(tpl, languageTag),
                    description = tpl.description,
                    uses = tpl.uses,
                    tagLabels = TemplateTagVocabulary.decode(tpl.tags)
                        .take(3)
                        .map { TemplateTagVocabulary.label(it, languageTag) },
                    modifier = Modifier.fillMaxWidth(),
                ) { onOpenTemplate(tpl.id) }
            }
            // Retry sits after the rows so a failed later page is retried where the user is looking.
            if (plan.showRetry) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Box(Modifier.fillMaxWidth().padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
                        CategoryChip(label = strings.ux.retryProcessing, selected = false, testTag = "templates:retry") { retryTick += 1 }
                    }
                }
            }
            if (plan.showPagingSentinel) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    // Composed only when scrolled to the end: load the next page.
                    LaunchedEffect(rows.size) { pages += 1 }
                    Spacer(Modifier.height(1.dp))
                }
            }
        }
    }

    if (showSearch) {
        SearchSheet(
            query = searchQuery,
            onQueryChange = { searchQuery = it },
            onDismiss = { showSearch = false },
            resultCount = totalMatches.toInt(),
        )
    }

    if (showTypeCreate) {
        val categoryChoices = listOf(
            "mine" to "My templates",
            "meeting" to "Meeting",
            "interview" to "Interview",
            "lecture" to "Lecture",
            "engineering" to "Engineering",
            "personal" to "Personal",
        )
        val promptStarters = listOf(
            "Executive TL;DR" to "## Overview\nSummarize the key outcome in 3 bullets.",
            "Action items" to "## Action Items\nList each task with Owner and Deadline.",
            "Decisions & Risks" to "## Decisions & Risks\nDocument agreed decisions and open blockers.",
            "Speaker notes" to "## Key Points by Speaker\nGroup highlights by speaker.",
        )
        ModalBottomSheet(
            onDismissRequest = { showTypeCreate = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = VelumSurface,
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(strings.createTemplate, style = MaterialTheme.typography.titleLarge, color = VelumInk)
                OutlinedTextField(
                    value = draftName,
                    onValueChange = { draftName = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(strings.templateName) },
                    singleLine = true,
                    shape = VelumShapes.Input,
                )
                OutlinedTextField(
                    value = draftDesc,
                    onValueChange = { draftDesc = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(strings.ux.templateDescription) },
                    maxLines = 2,
                    shape = VelumShapes.Input,
                )
                Text(strings.categories, style = MaterialTheme.typography.labelMedium, color = VelumInkSecondary)
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    categoryChoices.forEach { (slug, label) ->
                        ModePill(
                            label = label,
                            selected = draftCategory == slug,
                            onClick = { draftCategory = slug },
                        )
                    }
                }
                OutlinedTextField(
                    value = draftPrompt,
                    onValueChange = { draftPrompt = it },
                    modifier = Modifier.fillMaxWidth().height(150.dp),
                    label = { Text(strings.templatePrompt) },
                    shape = VelumShapes.Input,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    promptStarters.forEach { (label, block) ->
                        SuggestionChip("+ $label") {
                            draftPrompt = if (draftPrompt.isBlank()) block else "$draftPrompt\n\n$block"
                        }
                    }
                }
                if (providerSettings.profiles.size > 1) {
                    Text("Preferred AI provider (optional)", style = MaterialTheme.typography.labelMedium, color = VelumInkSecondary)
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ModePill(
                            label = "Default",
                            selected = draftProfileId == null,
                            onClick = { draftProfileId = null },
                        )
                        providerSettings.profiles.forEach { p ->
                            ModePill(
                                label = p.name,
                                selected = draftProfileId == p.id,
                                onClick = { draftProfileId = p.id },
                            )
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Set as default template", style = MaterialTheme.typography.titleSmall, color = VelumInk)
                        Text(
                            "Automatically use this template for new recordings",
                            style = MaterialTheme.typography.bodySmall,
                            color = VelumInkSecondary,
                        )
                    }
                    Switch(
                        checked = draftSetAsDefault,
                        onCheckedChange = { draftSetAsDefault = it },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = VelumOnBlack,
                            checkedTrackColor = VelumBlack,
                            uncheckedThumbColor = VelumInkSecondary,
                            uncheckedTrackColor = VelumAccentSubtle,
                        ),
                    )
                }
                BlackButton(
                    strings.save,
                    {
                        scope.launch {
                            val id = UserContentIds.template()
                            container.repository.upsertTemplate(
                                id = id,
                                name = draftName.trim(),
                                category = draftCategory,
                                description = draftDesc.trim().ifBlank { draftName.trim() },
                                systemPrompt = draftPrompt.trim(),
                                builtin = false,
                                preferredEndpointProfileId = draftProfileId,
                            )
                            if (draftSetAsDefault) {
                                container.settingsRepository.setDefaultTemplateId(id)
                            }
                            draftName = ""
                            draftDesc = ""
                            draftPrompt = ""
                            draftCategory = "mine"
                            draftSetAsDefault = false
                            draftProfileId = null
                            showTypeCreate = false
                            onOpenTemplate(id)
                        }
                    },
                    enabled = draftName.isNotBlank() && draftPrompt.isNotBlank(),
                )
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

private const val PAGE_SIZE = 60

@Composable
private fun CategoryChip(label: String, selected: Boolean, testTag: String, enabled: Boolean = true, onClick: () -> Unit) {
    val selectedState = LocalStrings.current.templatesFilterSelected
    Text(
        label,
        color = if (selected) VelumOnBlack else VelumInk,
        fontWeight = FontWeight.SemiBold,
        fontSize = 13.sp,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (selected) VelumBlack else VelumSurface)
            .testTag(testTag)
            .semantics {
                this.selected = selected
                role = Role.Button
                if (selected) stateDescription = selectedState
            }
            .alpha(if (enabled) 1f else 0.5f)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    )
}

@Composable
private fun ActiveFilterChip(label: String, removeDescription: String, testTag: String, onRemove: () -> Unit) {
    Row(
        Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(VelumBlack)
            .testTag(testTag)
            .semantics { contentDescription = removeDescription; role = Role.Button }
            .clickable(onClick = onRemove)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = VelumOnBlack, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
        Spacer(Modifier.width(6.dp))
        Icon(Icons.Outlined.Close, null, tint = VelumOnBlack, modifier = Modifier.size(14.dp))
    }
}

@Composable
private fun Tab(label: String, selected: Boolean, onClick: () -> Unit) {
    Column(Modifier.clickable(onClick = onClick)) {
        Text(
            label,
            color = if (selected) VelumInk else VelumInkSecondary,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            fontSize = 16.sp,
        )
        Spacer(Modifier.height(6.dp))
        Box(
            Modifier
                .width(72.dp)
                .height(2.dp)
                .background(if (selected) VelumBlack else Color.Transparent),
        )
    }
}

private fun templateDisplayName(tpl: Template, languageTag: String): String {
    val catalog = if (tpl.builtin != 0L) BuiltinTemplateCatalog.get(tpl.id) else null
    return catalog?.displayName(languageTag) ?: tpl.name
}

/** In-app credit: Velum PR contributor only — never Plaud author/official. */
private fun templateUiCredit(tpl: Template): String? =
    BuiltinTemplateCatalog.get(tpl.id)?.uiContributorCredit()

@Composable
private fun RankingCard(tpl: Template, rank: Int, languageTag: String, onClick: () -> Unit) {
    val strings = LocalStrings.current
    Column(
        Modifier
            .width(180.dp)
            .height(150.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(VelumSurface)
            .clickable(onClick = onClick)
            .padding(14.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Icon(Icons.Outlined.BarChart, null, tint = VelumInk, modifier = Modifier.size(28.dp))
            Box(
                Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color(0xFFD6C4A8))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            ) {
                Text(
                    strings.rankingBadgeFormat.replace("%d", rank.toString()),
                    fontSize = 11.sp,
                    color = VelumInk,
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(
            templateDisplayName(tpl, languageTag),
            fontWeight = FontWeight.SemiBold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(6.dp))
        Text(tpl.description, color = VelumInkSecondary, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.weight(1f))
        Text("${tpl.uses}", color = VelumInkSecondary, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun TemplateGridCard(
    name: String,
    description: String,
    uses: Long,
    tagLabels: List<String>,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    Column(
        modifier
            .height(138.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(VelumSurface)
            .clickable(onClick = onClick)
            .padding(14.dp),
    ) {
        Icon(VelumBrandIcons.VelumAi, null, tint = VelumInk, modifier = Modifier.size(20.dp))
        Spacer(Modifier.height(8.dp))
        Text(name, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(4.dp))
        Text(description, color = VelumInkSecondary, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (tagLabels.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            Text(
                tagLabels.joinToString(" · "),
                color = VelumInkSecondary,
                fontSize = 10.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(4.dp))
        Text("$uses", color = VelumInkSecondary, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

private fun templateLangLabel(lang: String, languageTag: String): String {
    val en = languageTag.lowercase().startsWith("en")
    return when (lang.lowercase()) {
        "en" -> if (en) "English" else "Inglês"
        "pt" -> if (en) "Portuguese" else "Português"
        "es" -> if (en) "Spanish" else "Espanhol"
        "de" -> if (en) "German" else "Alemão"
        "fr" -> if (en) "French" else "Francês"
        "zh" -> if (en) "Chinese" else "Chinês"
        "ja" -> if (en) "Japanese" else "Japonês"
        "ko" -> if (en) "Korean" else "Coreano"
        "ru" -> if (en) "Russian" else "Russo"
        "ar" -> if (en) "Arabic" else "Árabe"
        else -> lang
    }
}

@Composable
fun TemplateDetailScreen(
    container: AppContainer,
    templateId: String,
    onBack: () -> Unit,
) {
    val strings = LocalStrings.current
    val templateFlow = remember(container, templateId) { container.repository.observeTemplate(templateId) }
    val tpl = templateFlow.collectAsState(null).value
    val prefs by container.settingsRepository.preferences.collectAsState()
    val isDefault = tpl != null && prefs.defaultTemplateId == tpl.id
    var confirmDelete by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val contributorCredit = tpl?.let { templateUiCredit(it) }

    Column(Modifier.fillMaxSize().background(VelumBg).verticalScroll(rememberScrollState())) {
        // 48dp target, same 16dp inset around the 28dp glyph as before.
        Box(
            Modifier.padding(6.dp).size(48.dp).clickable(role = Role.Button, onClick = onBack),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Outlined.Close, strings.close, modifier = Modifier.size(28.dp), tint = VelumInk)
        }
        Box(
            Modifier
                .size(56.dp)
                .align(Alignment.CenterHorizontally)
                .clip(RoundedCornerShape(28.dp))
                .background(VelumSurface)
                .border(1.dp, VelumDivider, RoundedCornerShape(28.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Text("@", fontSize = 22.sp, fontWeight = FontWeight.Medium)
        }
        Spacer(Modifier.height(12.dp))
        Text(
            tpl?.let { templateDisplayName(it, strings.localeTag) } ?: "—",
            style = MaterialTheme.typography.displayLarge,
            color = VelumInk,
            modifier = Modifier.padding(horizontal = 24.dp).align(Alignment.CenterHorizontally),
        )
        Spacer(Modifier.height(6.dp))
        Text(
            buildString {
                tpl?.category?.let {
                    append(BuiltinTemplateCatalog.categoryLabel(it, strings.localeTag))
                    append(" · ")
                }
                append(tpl?.uses ?: 0)
            },
            color = VelumInkSecondary,
            fontSize = 13.sp,
            modifier = Modifier.align(Alignment.CenterHorizontally),
        )
        val detailTags = TemplateTagVocabulary.decode(tpl?.tags)
        if (detailTags.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Text(
                detailTags.take(6).joinToString(" · ") {
                    TemplateTagVocabulary.label(it, strings.localeTag)
                },
                color = VelumInkSecondary,
                fontSize = 12.sp,
                modifier = Modifier.padding(horizontal = 24.dp).align(Alignment.CenterHorizontally),
            )
        }
        if (!contributorCredit.isNullOrBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(
                contributorCredit,
                color = VelumInkSecondary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(horizontal = 24.dp).align(Alignment.CenterHorizontally),
            )
        }
        Spacer(Modifier.height(16.dp))
        Text(
            strings.ux.templateDescription,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 24.dp),
            color = VelumInk,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            tpl?.description.orEmpty(),
            color = VelumInk,
            fontSize = 15.sp,
            lineHeight = 22.sp,
            modifier = Modifier.padding(horizontal = 24.dp),
        )
        Spacer(Modifier.height(16.dp))
        Text(
            strings.ux.templatePromptSection.uppercase(),
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 24.dp),
            color = VelumInk,
        )
        Spacer(Modifier.height(6.dp))
        var editing by remember(tpl?.id) { mutableStateOf(false) }
        var promptDraft by remember(tpl?.id) { mutableStateOf(tpl?.system_prompt.orEmpty()) }
        var nameDraft by remember(tpl?.id) { mutableStateOf(tpl?.name.orEmpty()) }
        if (editing && tpl != null) {
            BasicTextField(
                value = nameDraft,
                onValueChange = { nameDraft = it },
                textStyle = TextStyle(color = VelumInk, fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp)
                    .border(1.dp, VelumDivider, RoundedCornerShape(8.dp))
                    .padding(10.dp),
            )
            Spacer(Modifier.height(8.dp))
            BasicTextField(
                value = promptDraft,
                onValueChange = { promptDraft = it },
                textStyle = TextStyle(color = VelumInk, fontSize = 14.sp, lineHeight = 20.sp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp)
                    .height(160.dp)
                    .border(1.dp, VelumDivider, RoundedCornerShape(8.dp))
                    .padding(10.dp),
            )
            Spacer(Modifier.height(12.dp))
            BlackButton(
                strings.save,
                {
                    scope.launch {
                        container.repository.upsertTemplate(
                            id = tpl.id,
                            name = nameDraft,
                            category = tpl.category,
                            description = tpl.description,
                            systemPrompt = promptDraft,
                            author = tpl.author,
                            builtin = false,
                            uses = tpl.uses,
                            tags = TemplateTagVocabulary.decode(tpl.tags),
                            lang = tpl.lang,
                            preferredModel = tpl.preferred_model,
                            preferredEndpointProfileId = tpl.preferred_endpoint_profile_id,
                        )
                        editing = false
                    }
                },
                Modifier.padding(horizontal = 24.dp),
            )
        } else {
            Text(
                tpl?.system_prompt.orEmpty(),
                color = VelumInk,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                modifier = Modifier.padding(horizontal = 24.dp),
            )
        }
        Spacer(Modifier.height(24.dp))
        if (tpl != null) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlineButton(
                    text = if (isDefault) "Default template ✓" else "Set as default",
                    onClick = {
                        container.settingsViewModel.runStorageAction {
                            container.settingsRepository.setDefaultTemplateId(if (isDefault) "" else tpl.id)
                        }
                    },
                    modifier = Modifier.weight(1f),
                )
                OutlineButton(
                    text = "Duplicate",
                    onClick = {
                        scope.launch {
                            val copyId = UserContentIds.template()
                            container.repository.upsertTemplate(
                                id = copyId,
                                name = "${tpl.name} (Copy)",
                                category = "mine",
                                description = tpl.description,
                                systemPrompt = tpl.system_prompt,
                                builtin = false,
                                preferredModel = tpl.preferred_model,
                                preferredEndpointProfileId = tpl.preferred_endpoint_profile_id,
                            )
                            onBack()
                        }
                    },
                    modifier = Modifier.weight(1f),
                )
            }
            if (tpl.builtin == 0L) {
                Spacer(Modifier.height(10.dp))
                OutlineActionButton(
                    text = strings.delete,
                    onClick = { confirmDelete = true },
                    destructive = true,
                    modifier = Modifier.padding(horizontal = 24.dp),
                )
            }
        }
        Spacer(Modifier.height(20.dp))
        Row(
            Modifier.fillMaxWidth().padding(20.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (tpl != null) {
                Box(
                    Modifier
                        .size(52.dp)
                        .border(1.dp, VelumDivider, RoundedCornerShape(10.dp))
                        .clickable(role = Role.Button) {
                            if (!editing) {
                                nameDraft = tpl.name
                                promptDraft = tpl.system_prompt
                            }
                            editing = !editing
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(if (editing) Icons.Outlined.Close else Icons.Outlined.Edit, if (editing) strings.cancel else strings.edit, tint = VelumInk)
                }
            }
            BlackButton(strings.close, onBack, Modifier.weight(1f))
        }
    }

    if (confirmDelete && tpl != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete template?") },
            text = { Text("Remove \"${tpl.name}\" from your custom templates?") },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDelete = false
                        scope.launch {
                            if (isDefault) container.settingsRepository.setDefaultTemplateId("")
                            container.repository.deleteTemplate(tpl.id)
                            onBack()
                        }
                    },
                ) { Text(strings.delete, color = VelumDestructive) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text(strings.cancel) }
            },
        )
    }
}

/**
 * Imports the full template catalog for the Discover "All" tier. Leaving the tab (or the screen) cancels the effect:
 * that is not a failure, so it must not show "import failed"; the running flag is cleared either way.
 */
internal suspend fun runFullCatalogImport(
    import: suspend () -> Unit,
    onRunning: (Boolean) -> Unit,
    onFailed: () -> Unit,
) {
    onRunning(true)
    try {
        import()
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        onFailed()
    } finally {
        onRunning(false)
    }
}

