package com.example.engine

import com.example.data.local.AppProjectEntity

enum class GeneratedAppArchetype(
    val displayLabel: String,
    val primaryHex: String,
    val accentHex: String,
    val tags: List<String>,
    val tabLabels: Triple<String, String, String>
) {
    ADHD_FOCUS(
        displayLabel = "Focus Companion",
        primaryHex = "#2E6B57",
        accentHex = "#C2754F",
        tags = listOf("Gentle", "Medium", "Focus"),
        tabLabels = Triple("Focus", "Queue", "Notes AI")
    ),
    BUDGET(
        displayLabel = "Budget & Expense App",
        primaryHex = "#1E6B52",
        accentHex = "#C97A2B",
        tags = listOf("Food", "Bills", "Home", "Transit", "Fun"),
        tabLabels = Triple("Overview", "Log Spend", "History")
    ),
    HR_HUB(
        displayLabel = "Team & HR Workspace",
        primaryHex = "#35507D",
        accentHex = "#2E6F5E",
        tags = listOf("Onboarding", "PTO", "Team Note", "Review"),
        tabLabels = Triple("Hub", "Records", "Policy AI")
    ),
    GROCERY(
        displayLabel = "Grocery & Meal Planner",
        primaryHex = "#2F6B4F",
        accentHex = "#C4653F",
        tags = listOf("Produce", "Dairy", "Pantry", "Meals"),
        tabLabels = Triple("List", "By Aisle", "Recipes AI")
    ),
    STUDY_CARDS(
        displayLabel = "Flashcard Study App",
        primaryHex = "#1E626A",
        accentHex = "#B87A2C",
        tags = listOf("Concept", "Formula", "Vocab", "Review"),
        tabLabels = Triple("Study", "Deck", "Tutor AI")
    ),
    HABIT_JOURNAL(
        displayLabel = "Mood & Habit Journal",
        primaryHex = "#336858",
        accentHex = "#7A5B85",
        tags = listOf("Calm", "Good", "Grateful", "Low Energy"),
        tabLabels = Triple("Today", "Journal", "Notes AI")
    ),
    CALCULATOR(
        displayLabel = "Dark Mode Calculator",
        primaryHex = "#2E6B57",
        accentHex = "#C2754F",
        tags = listOf("Calc"),
        tabLabels = Triple("Calc", "History", "Notes")
    ),
    SNAKE_GAME(
        displayLabel = "Snake Arcade",
        primaryHex = "#2E6B57",
        accentHex = "#E07A5F",
        tags = listOf("Classic", "Turbo", "Chill"),
        tabLabels = Triple("Play", "Scores", "Notes")
    ),
    TIC_TAC_TOE(
        displayLabel = "Tic-Tac-Toe Arena",
        primaryHex = "#2E6B57",
        accentHex = "#C2754F",
        tags = listOf("vs AI", "2P"),
        tabLabels = Triple("Play", "Scores", "Notes")
    ),
    NOTEPAD(
        displayLabel = "Offline Notepad",
        primaryHex = "#2E6B57",
        accentHex = "#4E6A85",
        tags = listOf("Note", "Idea", "Draft", "Pinned"),
        tabLabels = Triple("Write", "Notes", "Search")
    ),
    GENERAL(
        displayLabel = "Interactive Offline App",
        primaryHex = "#2E6B57",
        accentHex = "#4E6A85",
        tags = listOf("Gentle", "Medium", "Priority"),
        tabLabels = Triple("Home", "Items", "Notes AI")
    )
}

/**
 * Generates a real, standalone, 100% offline interactive mobile app (`app/index.html`)
 * with zero external network dependencies, tailored UI/workflows per domain, live SQLite CRUD
 * via the `window.ForgeLocal` Android bridge (plus `localStorage` fallback when exported),
 * and local Vector RAG search.
 */
class OfflineRunnableAppGenerator(
    private val persistenceJs: String = ForgePersistenceJs.loadFromModulePaths()
) {

    fun detectArchetype(project: AppProjectEntity, blueprint: AppBlueprint): GeneratedAppArchetype {
        val text = buildString {
            append(project.name).append(' ')
            append(project.description).append(' ')
            append(blueprint.appTitle).append(' ')
            append(blueprint.subtitle).append(' ')
            blueprint.blocks.forEach { append(it.title).append(' ').append(it.subtitle).append(' ') }
        }.lowercase()

        return when {
            listOf("calculator", "scientific calc", "math calc").any { text.contains(it) } ||
                Regex("\\bcalc\\b").containsMatchIn(text) ->
                GeneratedAppArchetype.CALCULATOR
            listOf("snake", "arcade snake", "snake game").any { text.contains(it) } ->
                GeneratedAppArchetype.SNAKE_GAME
            listOf("tic-tac-toe", "tic tac toe", "tictactoe", "noughts and crosses").any { text.contains(it) } ->
                GeneratedAppArchetype.TIC_TAC_TOE
            listOf("notepad", "scratchpad", "markdown editor", "quick memo").any { text.contains(it) } ->
                GeneratedAppArchetype.NOTEPAD
            listOf("adhd", "neurodivergent", "pomodoro", "focus timer", "focus companion", "dopamine", "executive").any { text.contains(it) } ->
                GeneratedAppArchetype.ADHD_FOCUS
            listOf("budget", "expense", "spending", "finance", "money", "bill").any { text.contains(it) } ->
                GeneratedAppArchetype.BUDGET
            listOf("hr", "human resource", "employee", "onboarding", "staff", "pto", "team hub").any { text.contains(it) } ->
                GeneratedAppArchetype.HR_HUB
            listOf("grocery", "groceries", "shopping", "pantry", "meal", "recipe", "aisle").any { text.contains(it) } ->
                GeneratedAppArchetype.GROCERY
            listOf("study", "flashcard", "exam", "quiz", "vocab", "course").any { text.contains(it) } ->
                GeneratedAppArchetype.STUDY_CARDS
            listOf("habit", "journal", "diary", "mood", "gratitude", "wellness", "routine").any { text.contains(it) } ->
                GeneratedAppArchetype.HABIT_JOURNAL
            else -> GeneratedAppArchetype.GENERAL
        }
    }

    fun resolvePrimaryTable(blueprint: AppBlueprint): String {
        val candidate = blueprint.blocks
            .firstOrNull { it.type == UiBlockType.SQL_FORM || it.type == UiBlockType.SQL_LIST }
            ?.boundTable
            ?.replace(Regex("[^a-zA-Z0-9_]"), "")
            ?.takeIf { it.isNotBlank() }
        if (candidate != null) return candidate

        val slug = blueprint.appTitle.lowercase()
            .replace(Regex("[^a-z0-9]+"), "_")
            .trim('_')
            .take(20)
            .let { if (it.isBlank() || it.first().isDigit()) "app_$it" else it }
        return "${slug}_entries"
    }

    fun generateStandaloneHtml(
        project: AppProjectEntity,
        blueprint: AppBlueprint
    ): String {
        val archetype = detectArchetype(project, blueprint)
        val primaryTable = resolvePrimaryTable(blueprint)
        val titleEsc = escapeHtml(blueprint.appTitle.ifBlank { project.name })
        val subtitleEsc = escapeHtml(blueprint.subtitle.ifBlank { project.description }.take(120))
        val tableJs = escapeJs(primaryTable)

        when (archetype) {
            GeneratedAppArchetype.CALCULATOR ->
                return OfflinePlayableAppsGenerator.generateCalculatorHtml(titleEsc, subtitleEsc, tableJs, persistenceJs)
            GeneratedAppArchetype.SNAKE_GAME ->
                return OfflinePlayableAppsGenerator.generateSnakeHtml(titleEsc, subtitleEsc, tableJs, persistenceJs)
            GeneratedAppArchetype.TIC_TAC_TOE ->
                return OfflinePlayableAppsGenerator.generateTicTacToeHtml(titleEsc, subtitleEsc, tableJs, persistenceJs)
            GeneratedAppArchetype.NOTEPAD ->
                return OfflinePlayableAppsGenerator.generateNotepadHtml(titleEsc, subtitleEsc, tableJs, persistenceJs)
            else -> Unit
        }

        val ragCollection = blueprint.blocks
            .firstOrNull { it.type == UiBlockType.LOCAL_AI_PANEL }
            ?.boundCollection
            ?.ifBlank { project.ragCollection }
            ?: project.ragCollection.ifBlank { "architecture" }

        val customNotes = blueprint.blocks
            .filter { it.type == UiBlockType.NOTE_CARD }
            .map { it.title to it.subtitle }
        val customTipTitle = customNotes.firstOrNull()?.first ?: when (archetype) {
            GeneratedAppArchetype.ADHD_FOCUS -> "One Gentle Step"
            GeneratedAppArchetype.BUDGET -> "Private Offline Ledger"
            GeneratedAppArchetype.HR_HUB -> "Confidential Local Workspace"
            GeneratedAppArchetype.GROCERY -> "Smart Shopping Tip"
            GeneratedAppArchetype.STUDY_CARDS -> "Active Recall Tip"
            GeneratedAppArchetype.HABIT_JOURNAL -> "Zero-Guilt Progress"
            else -> "Private On-Device App"
        }
        val customTipBody = customNotes.firstOrNull()?.second ?: when (archetype) {
            GeneratedAppArchetype.ADHD_FOCUS -> "Pick just one small task, start a 5 or 10 minute timer, and celebrate finishing it."
            GeneratedAppArchetype.BUDGET -> "Every expense stays encrypted on your phone — zero bank logins or cloud tracking."
            GeneratedAppArchetype.HR_HUB -> "All team records, PTO requests, and notes remain strictly on-device."
            GeneratedAppArchetype.GROCERY -> "Tap items as you shop to check them off and watch your cart progress fill."
            GeneratedAppArchetype.STUDY_CARDS -> "Tap any card to flip between prompt and answer, then mark Mastered when ready."
            GeneratedAppArchetype.HABIT_JOURNAL -> "Small daily check-ins build calm momentum without streak anxiety."
            else -> "Everything you add saves automatically to your phone's local SQLite database."
        }

        val hasTimerFeature = archetype == GeneratedAppArchetype.ADHD_FOCUS ||
            blueprint.blocks.any { (it.title + " " + it.subtitle).lowercase().contains("timer") }
        val tagsJson = archetype.tags.joinToString(",") { "\"${escapeJs(it)}\"" }
        val tipTitleEsc = escapeHtml(customTipTitle)
        val tipBodyEsc = escapeHtml(customTipBody)
        val tab1 = escapeHtml(archetype.tabLabels.first)
        val tab2 = escapeHtml(archetype.tabLabels.second)
        val tab3 = escapeHtml(archetype.tabLabels.third)

        val tab1Markup = when (archetype) {
            GeneratedAppArchetype.ADHD_FOCUS -> buildAdhdFocusTabMarkup(tipTitleEsc, tipBodyEsc)
            GeneratedAppArchetype.BUDGET -> buildBudgetOverviewMarkup(tipTitleEsc, tipBodyEsc)
            GeneratedAppArchetype.HR_HUB -> buildHrHubMarkup(tipTitleEsc, tipBodyEsc)
            GeneratedAppArchetype.GROCERY -> buildGroceryListTabMarkup()
            GeneratedAppArchetype.STUDY_CARDS -> buildStudyFlashcardTabMarkup(tipTitleEsc, tipBodyEsc)
            GeneratedAppArchetype.HABIT_JOURNAL -> buildHabitMoodTabMarkup(tipTitleEsc, tipBodyEsc)
            else -> buildGeneralHomeMarkup(hasTimerFeature, tipTitleEsc, tipBodyEsc)
        }

        val tab2Markup = when (archetype) {
            GeneratedAppArchetype.BUDGET -> buildBudgetLogFormMarkup()
            GeneratedAppArchetype.GROCERY -> buildGroceryAisleMarkup()
            GeneratedAppArchetype.STUDY_CARDS -> buildStudyDeckMarkup()
            else -> buildInteractiveQueueTabMarkup(archetype)
        }

        val tab3Markup = when (archetype) {
            GeneratedAppArchetype.BUDGET -> buildBudgetHistoryMarkup()
            else -> buildOfflineAiSearchTabMarkup(archetype)
        }

        return """
<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="UTF-8" />
<meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no" />
<title>$titleEsc</title>
<style>
  :root {
    --primary: ${archetype.primaryHex};
    --accent: ${archetype.accentHex};
    --bg: #F6F4EE;
    --surface: #FFFFFF;
    --surface-soft: #EFECE3;
    --text: #1B2420;
    --muted: #5C6862;
    --border: rgba(27, 36, 32, 0.11);
    --success: #2A7B56;
    --danger: #C2463E;
    --shadow: 0 2px 10px rgba(27, 36, 32, 0.06);
  }
  body.dark {
    --bg: #121715;
    --surface: #1B221F;
    --surface-soft: #242E2A;
    --text: #F2F4F1;
    --muted: #9FB0A8;
    --border: rgba(242, 244, 241, 0.12);
    --shadow: 0 2px 12px rgba(0, 0, 0, 0.35);
  }
  * { box-sizing: border-box; -webkit-tap-highlight-color: transparent; }
  html, body {
    margin: 0; padding: 0;
    background: var(--bg);
    color: var(--text);
    font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, "Helvetica Neue", Arial, sans-serif;
    line-height: 1.45;
    min-height: 100vh;
  }
  .app-shell {
    max-width: 680px;
    margin: 0 auto;
    min-height: 100vh;
    display: flex;
    flex-direction: column;
    padding-bottom: 84px;
  }
  .app-header {
    position: sticky;
    top: 0;
    z-index: 20;
    background: var(--surface);
    border-bottom: 1px solid var(--border);
    padding: 14px 16px 12px;
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 12px;
  }
  .app-title-wrap { min-width: 0; flex: 1; }
  .app-badge {
    display: inline-flex;
    align-items: center;
    gap: 5px;
    font-size: 11px;
    font-weight: 600;
    color: var(--primary);
    background: color-mix(in srgb, var(--primary) 12%, transparent);
    padding: 3px 9px;
    border-radius: 999px;
    margin-bottom: 4px;
  }
  .app-title {
    margin: 0;
    font-size: 19px;
    font-weight: 700;
    letter-spacing: -0.02em;
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
  }
  .app-sub {
    margin: 2px 0 0;
    font-size: 12px;
    color: var(--muted);
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
  }
  .icon-btn {
    min-width: 44px;
    min-height: 44px;
    border-radius: 12px;
    border: 1px solid var(--border);
    background: var(--surface-soft);
    color: var(--text);
    display: inline-flex;
    align-items: center;
    justify-content: center;
    cursor: pointer;
    font-size: 16px;
  }
  main {
    padding: 16px;
    display: flex;
    flex-direction: column;
    gap: 14px;
  }
  .tab-panel { display: none; flex-direction: column; gap: 14px; }
  .tab-panel.active { display: flex; }
  .card {
    background: var(--surface);
    border: 1px solid var(--border);
    border-radius: 20px;
    padding: 16px;
    box-shadow: var(--shadow);
  }
  .card-hero {
    background: linear-gradient(135deg, var(--primary), color-mix(in srgb, var(--primary) 72%, #111));
    color: #fff;
    border: none;
  }
  .card-hero .muted { color: rgba(255,255,255,0.82); }
  .card h2 { margin: 0 0 6px; font-size: 16px; font-weight: 700; }
  .card h3 { margin: 0 0 6px; font-size: 14px; font-weight: 700; }
  .muted { color: var(--muted); font-size: 13px; margin: 0; }
  .stats-grid {
    display: grid;
    grid-template-columns: repeat(3, 1fr);
    gap: 10px;
  }
  .stat-box {
    background: var(--surface-soft);
    border-radius: 14px;
    padding: 12px 10px;
    text-align: center;
  }
  .stat-val { font-size: 22px; font-weight: 800; color: var(--primary); display: block; }
  .stat-lbl { font-size: 11px; color: var(--muted); font-weight: 600; text-transform: uppercase; letter-spacing: 0.04em; }
  .progress-track {
    width: 100%;
    height: 10px;
    background: var(--surface-soft);
    border-radius: 999px;
    overflow: hidden;
    margin-top: 8px;
  }
  .progress-fill {
    height: 100%;
    background: var(--primary);
    border-radius: 999px;
    transition: width 0.25s ease;
  }
  .chip-row {
    display: flex;
    flex-wrap: wrap;
    gap: 8px;
    margin: 10px 0;
  }
  .chip {
    min-height: 38px;
    padding: 6px 13px;
    border-radius: 999px;
    border: 1px solid var(--border);
    background: var(--surface-soft);
    color: var(--text);
    font-size: 13px;
    font-weight: 600;
    cursor: pointer;
  }
  .chip.active {
    background: var(--primary);
    color: #fff;
    border-color: var(--primary);
  }
  .field {
    width: 100%;
    min-height: 46px;
    padding: 11px 14px;
    border-radius: 14px;
    border: 1px solid var(--border);
    background: var(--bg);
    color: var(--text);
    font-size: 15px;
    font-family: inherit;
    outline: none;
  }
  .field:focus { border-color: var(--primary); box-shadow: 0 0 0 3px color-mix(in srgb, var(--primary) 18%, transparent); }
  .row { display: flex; gap: 10px; align-items: center; }
  .row-between { display: flex; justify-content: space-between; align-items: center; gap: 10px; }
  .btn {
    min-height: 46px;
    padding: 10px 18px;
    border-radius: 14px;
    border: none;
    background: var(--primary);
    color: #fff;
    font-size: 14px;
    font-weight: 700;
    cursor: pointer;
    display: inline-flex;
    align-items: center;
    justify-content: center;
    gap: 8px;
  }
  .btn:active { transform: scale(0.98); }
  .btn-soft {
    background: var(--surface-soft);
    color: var(--text);
    border: 1px solid var(--border);
  }
  .btn-accent { background: var(--accent); color: #fff; }
  .btn-full { width: 100%; }
  .item-list { display: flex; flex-direction: column; gap: 10px; }
  .item-row {
    display: flex;
    align-items: center;
    gap: 12px;
    padding: 12px;
    border-radius: 16px;
    background: var(--surface-soft);
    border: 1px solid var(--border);
  }
  .item-row.done { opacity: 0.68; }
  .check-btn {
    min-width: 44px;
    min-height: 44px;
    border-radius: 12px;
    border: 2px solid var(--primary);
    background: var(--surface);
    color: var(--primary);
    font-size: 18px;
    font-weight: 800;
    cursor: pointer;
    flex-shrink: 0;
  }
  .item-row.done .check-btn {
    background: var(--primary);
    color: #fff;
  }
  .item-body { flex: 1; min-width: 0; }
  .item-title {
    font-size: 15px;
    font-weight: 600;
    word-break: break-word;
  }
  .item-row.done .item-title { text-decoration: line-through; }
  .item-meta {
    display: flex;
    flex-wrap: wrap;
    gap: 6px;
    margin-top: 4px;
    align-items: center;
  }
  .pill {
    font-size: 11px;
    font-weight: 700;
    padding: 2px 8px;
    border-radius: 999px;
    background: color-mix(in srgb, var(--primary) 14%, transparent);
    color: var(--primary);
  }
  .del-btn {
    min-width: 44px;
    min-height: 44px;
    border-radius: 12px;
    border: none;
    background: transparent;
    color: var(--muted);
    font-size: 18px;
    cursor: pointer;
    flex-shrink: 0;
  }
  .del-btn:hover { color: var(--danger); }
  .timer-wrap {
    display: flex;
    flex-direction: column;
    align-items: center;
    padding: 8px 0 4px;
  }
  .timer-ring { position: relative; width: 176px; height: 176px; display: flex; align-items: center; justify-content: center; }
  .timer-ring svg { position: absolute; inset: 0; transform: rotate(-90deg); }
  .timer-readout { font-size: 38px; font-weight: 800; letter-spacing: -0.02em; font-variant-numeric: tabular-nums; }
  .timer-sub { font-size: 12px; color: var(--muted); margin-top: 2px; }
  .bar-row { display: flex; flex-direction: column; gap: 4px; margin-bottom: 10px; }
  .flashcard {
    min-height: 190px;
    border-radius: 22px;
    padding: 22px;
    background: linear-gradient(145deg, var(--primary), color-mix(in srgb, var(--accent) 55%, var(--primary)));
    color: #fff;
    display: flex;
    flex-direction: column;
    justify-content: center;
    align-items: center;
    text-align: center;
    cursor: pointer;
    user-select: none;
  }
  .flashcard-side { font-size: 11px; text-transform: uppercase; letter-spacing: 0.1em; opacity: 0.8; margin-bottom: 10px; }
  .flashcard-text { font-size: 20px; font-weight: 700; line-height: 1.35; }
  .ai-box {
    white-space: pre-wrap;
    background: var(--surface-soft);
    border: 1px solid var(--border);
    border-radius: 14px;
    padding: 13px;
    font-size: 13px;
    line-height: 1.5;
    margin-top: 10px;
  }
  .mood-grid {
    display: grid;
    grid-template-columns: repeat(2, 1fr);
    gap: 8px;
    margin-top: 10px;
  }
  .toast {
    position: fixed;
    left: 50%;
    bottom: 84px;
    transform: translateX(-50%) translateY(20px);
    background: #1B2420;
    color: #fff;
    padding: 10px 16px;
    border-radius: 999px;
    font-size: 13px;
    font-weight: 600;
    opacity: 0;
    pointer-events: none;
    transition: opacity 0.2s, transform 0.2s;
    z-index: 50;
  }
  .toast.show { opacity: 1; transform: translateX(-50%) translateY(0); }
  .bottom-nav {
    position: fixed;
    left: 0; right: 0; bottom: 0;
    background: var(--surface);
    border-top: 1px solid var(--border);
    display: flex;
    justify-content: space-around;
    padding: 6px 8px calc(6px + env(safe-area-inset-bottom, 0px));
    z-index: 30;
  }
  .nav-btn {
    flex: 1;
    max-width: 180px;
    min-height: 52px;
    border: none;
    background: transparent;
    color: var(--muted);
    font-size: 12px;
    font-weight: 600;
    display: flex;
    flex-direction: column;
    align-items: center;
    justify-content: center;
    gap: 3px;
    border-radius: 14px;
    cursor: pointer;
  }
  .nav-btn.active {
    color: var(--primary);
    background: color-mix(in srgb, var(--primary) 11%, transparent);
  }
  .nav-icon { font-size: 18px; line-height: 1; }
</style>
</head>
<body>
<div class="app-shell">
  <header class="app-header">
    <div class="app-title-wrap">
      <div class="app-badge">● Offline • Private DB</div>
      <h1 class="app-title">$titleEsc</h1>
      <p class="app-sub">$subtitleEsc</p>
    </div>
    <button class="icon-btn" id="themeToggleBtn" aria-label="Toggle dark mode" title="Toggle theme">◐</button>
  </header>

  <main>
    <section id="tab-0" class="tab-panel active">
      $tab1Markup
    </section>
    <section id="tab-1" class="tab-panel">
      $tab2Markup
    </section>
    <section id="tab-2" class="tab-panel">
      $tab3Markup
    </section>
  </main>
</div>

<div id="toast" class="toast" role="status" aria-live="polite"></div>

<nav class="bottom-nav" aria-label="App Navigation">
  <button class="nav-btn active" data-tab="0"><span class="nav-icon">◉</span><span>$tab1</span></button>
  <button class="nav-btn" data-tab="1"><span class="nav-icon">☰</span><span>$tab2</span></button>
  <button class="nav-btn" data-tab="2"><span class="nav-icon">✦</span><span>$tab3</span></button>
</nav>

<script>
$persistenceJs
</script>

<script>
(function() {
  const ARCHETYPE = "${archetype.name}";
  const TABLE = "${escapeJs(primaryTable)}";
  const COLLECTION = "${escapeJs(ragCollection)}";
  const TAGS = [$tagsJson];
  let selectedTag = TAGS[0] || "Gentle";
  let activeFilter = "ALL";
  let searchQuery = "";
  let records = [];

  // Timer state
  let timerDurationSec = 10 * 60;
  let timerRemainingSec = timerDurationSec;
  let timerInterval = null;

  // Flashcard state
  let cardIndex = 0;
  let cardFlipped = false;

  const hasBridge = typeof window.ForgeLocal !== "undefined";
  const STORAGE_KEY = "forgelocal_fallback_" + TABLE;
  window.FORGE_STORAGE_CONTRACT = { tables: ["${escapeJs(primaryTable)}"], storageKeys: ["forgelocal_fallback_${escapeJs(primaryTable)}"] };

  function showToast(msg) {
    const el = document.getElementById("toast");
    if (!el) return;
    el.textContent = msg;
    el.classList.add("show");
    clearTimeout(window.__toastT);
    window.__toastT = setTimeout(() => el.classList.remove("show"), 2000);
  }

  function escapeHtml(str) {
    return String(str == null ? "" : str)
      .replace(/&/g, "&amp;")
      .replace(/</g, "&lt;")
      .replace(/>/g, "&gt;")
      .replace(/"/g, "&quot;")
      .replace(/'/g, "&#39;");
  }

  const store = ForgePersistence.createRuntime({ table: TABLE, storageKey: STORAGE_KEY });
  store.onChange(function(rows) { records = rows; renderAll(); });

  function forgeCaptureInputs() {
    const snap = [];
    document.querySelectorAll("input, textarea").forEach((el) => {
      if (el.type === "button" || el.type === "submit" || el.type === "checkbox" || el.type === "radio") return;
      snap.push({ el, value: el.value });
    });
    return snap;
  }
  function forgeClearSubmittedInputs(snapshot) {
    // Clear submitted fields after a confirmed successful retry — only when
    // unchanged since the failure; newer input is always preserved.
    snapshot.forEach((entry) => {
      if (entry.el.isConnected && entry.el.value === entry.value) entry.el.value = "";
    });
  }

  function showSaveError(res) {
    let banner = document.getElementById("save-error-banner");
    if (!banner) {
      banner = document.createElement("div");
      banner.id = "save-error-banner";
      banner.setAttribute("role", "alert");
      banner.style.cssText = "position:fixed;left:12px;right:12px;bottom:76px;z-index:60;background:#7A2E2E;color:#fff;padding:12px 14px;border-radius:12px;display:flex;gap:10px;align-items:center;justify-content:space-between;font-size:14px;box-shadow:0 4px 16px rgba(0,0,0,0.25);";
      const text = document.createElement("span");
      text.id = "save-error-text";
      text.style.flex = "1";
      const retry = document.createElement("button");
      retry.type = "button";
      retry.textContent = "Retry";
      retry.style.cssText = "background:#fff;color:#7A2E2E;border:none;border-radius:8px;padding:8px 14px;font-weight:600;min-height:40px;cursor:pointer;";
      retry.addEventListener("click", () => {
        const r2 = store.retryLast();
        if (r2.ok) {
          forgeClearSubmittedInputs(banner._forgeSnapshot || []);
          banner.remove();
          showToast("Saved offline");
        } else {
          const t = document.getElementById("save-error-text");
          if (t) t.textContent = r2.message || "Still unable to save. Your information is still here.";
        }
      });
      const dismiss = document.createElement("button");
      dismiss.type = "button";
      dismiss.textContent = "Dismiss";
      dismiss.setAttribute("aria-label", "Dismiss error");
      dismiss.style.cssText = "background:transparent;color:#fff;border:1px solid rgba(255,255,255,0.6);border-radius:8px;padding:8px 10px;min-height:40px;cursor:pointer;";
      dismiss.addEventListener("click", () => banner.remove());
      banner.appendChild(text);
      banner.appendChild(retry);
      banner.appendChild(dismiss);
      document.body.appendChild(banner);
    }
    banner._forgeSnapshot = forgeCaptureInputs();
    const t = document.getElementById("save-error-text");
    if (t) t.textContent = res.message || "Could not save. Your information is still here.";
  }

  function loadRecords() {
    store.loadRecords();
  }

  function addRecord(title, tag, status) {
    if (!String(title || "").trim()) return false;
    const res = store.add(title, tag || selectedTag || "Gentle", status || "Open");
    if (res.ok) {
      showToast("Saved offline");
      return true;
    }
    showSaveError(res);
    return false;
  }

  function toggleRecord(id) {
    const res = store.toggle(id);
    if (!res.ok) showSaveError(res);
  }

  function deleteRecord(id) {
    const res = store.remove(id);
    if (res.ok) showToast("Removed"); else showSaveError(res);
  }

  function clearDone() {
    const res = store.clearCompleted();
    if (res.ok) showToast("Cleared completed items"); else showSaveError(res);
  }

  function getRowTitle(r) { return r.title || r.name || "Untitled"; }
  function getRowTag(r) { return r.priority || r.location || "Saved"; }
  function isDone(r) { return String(r.status || "").toLowerCase() === "done"; }

  function parseExpenseAmount(title) {
    const m = String(title || "").match(/\$\s*([0-9]+(?:\.[0-9]{1,2})?)|^([0-9]+(?:\.[0-9]{1,2})?)\b/);
    if (!m) return 0;
    const val = parseFloat(m[1] || m[2] || "0");
    return isNaN(val) ? 0 : val;
  }

  function renderTagChips(containerId) {
    const box = document.getElementById(containerId);
    if (!box) return;
    box.innerHTML = TAGS.map(t =>
      `<button type="button" class="chip ${'$'}{selectedTag === t ? "active" : ""}" data-tag="${'$'}{escapeHtml(t)}">${'$'}{escapeHtml(t)}</button>`
    ).join("");
    box.querySelectorAll(".chip").forEach(btn => {
      btn.addEventListener("click", () => {
        selectedTag = btn.getAttribute("data-tag");
        renderTagChips(containerId);
      });
    });
  }

  function renderItemList(containerId, items) {
    const el = document.getElementById(containerId);
    if (!el) return;
    if (!items.length) {
      el.innerHTML = `<p class="muted" style="text-align:center;padding:18px 8px;">Nothing saved here yet — add your first item above.</p>`;
      return;
    }
    el.innerHTML = items.map(r => {
      const done = isDone(r);
      return `<div class="item-row ${'$'}{done ? "done" : ""}">
        <button type="button" class="check-btn" data-toggle="${'$'}{r.id}" aria-label="Toggle complete">${'$'}{done ? "✓" : ""}</button>
        <div class="item-body">
          <div class="item-title">${'$'}{escapeHtml(getRowTitle(r))}</div>
          <div class="item-meta">
            <span class="pill">${'$'}{escapeHtml(getRowTag(r))}</span>
            <span class="muted" style="font-size:11px;">${'$'}{done ? "Done" : "Open"}${'$'}{r.created_at ? " • " + escapeHtml(String(r.created_at).slice(0,10)) : ""}</span>
          </div>
        </div>
        <button type="button" class="del-btn" data-del="${'$'}{r.id}" aria-label="Delete item">✕</button>
      </div>`;
    }).join("");
    el.querySelectorAll("[data-toggle]").forEach(btn =>
      btn.addEventListener("click", () => toggleRecord(btn.getAttribute("data-toggle")))
    );
    el.querySelectorAll("[data-del]").forEach(btn =>
      btn.addEventListener("click", () => deleteRecord(btn.getAttribute("data-del")))
    );
  }

  function renderStats() {
    const total = records.length;
    const done = records.filter(isDone).length;
    const open = total - done;
    const pct = total === 0 ? 0 : Math.round((done / total) * 100);

    const set = (id, val) => { const e = document.getElementById(id); if (e) e.textContent = val; };
    set("statOpen", open);
    set("statDone", done);
    set("statTotal", total);
    set("progressLabel", total === 0 ? "Ready for your first step" : `${'$'}{done} of ${'$'}{total} completed (${'$'}{pct}%)`);
    const fill = document.getElementById("progressFill");
    if (fill) fill.style.width = pct + "%";

    // Budget totals & breakdown chart
    if (ARCHETYPE === "BUDGET") {
      let sum = 0;
      const byCat = {};
      records.forEach(r => {
        const amt = parseExpenseAmount(getRowTitle(r));
        sum += amt;
        const cat = getRowTag(r);
        byCat[cat] = (byCat[cat] || 0) + amt;
      });
      set("budgetTotal", "$" + sum.toFixed(2));
      set("budgetCount", total + (total === 1 ? " entry" : " entries"));
      const chart = document.getElementById("budgetChart");
      if (chart) {
        const entries = Object.entries(byCat).sort((a, b) => b[1] - a[1]);
        if (!entries.length) {
          chart.innerHTML = `<p class="muted">Log an expense with a dollar amount to see your live category chart.</p>`;
        } else {
          const maxAmt = Math.max(...entries.map(e => e[1]), 1);
          chart.innerHTML = entries.map(([cat, amt]) => {
            const w = Math.max(6, Math.round((amt / maxAmt) * 100));
            return `<div class="bar-row">
              <div class="row-between"><strong style="font-size:13px;">${'$'}{escapeHtml(cat)}</strong><span class="muted">$${'$'}{amt.toFixed(2)}</span></div>
              <div class="progress-track"><div class="progress-fill" style="width:${'$'}{w}%"></div></div>
            </div>`;
          }).join("");
        }
      }
    }

    // Grocery aisles grouped
    if (ARCHETYPE === "GROCERY") {
      const aisleBox = document.getElementById("aisleGroups");
      if (aisleBox) {
        const grouped = {};
        records.forEach(r => {
          const k = getRowTag(r);
          if (!grouped[k]) grouped[k] = [];
          grouped[k].push(r);
        });
        const keys = Object.keys(grouped);
        if (!keys.length) {
          aisleBox.innerHTML = `<div class="card"><p class="muted">Add grocery items on the List tab to group them by aisle.</p></div>`;
        } else {
          aisleBox.innerHTML = keys.map(k => {
            const rowsHtml = grouped[k].map(r => `<div class="item-row ${'$'}{isDone(r) ? "done" : ""}" style="margin-top:8px;">
              <button type="button" class="check-btn" data-toggle="${'$'}{r.id}">${'$'}{isDone(r) ? "✓" : ""}</button>
              <div class="item-body"><div class="item-title">${'$'}{escapeHtml(getRowTitle(r))}</div></div>
            </div>`).join("");
            return `<div class="card"><h3>${'$'}{escapeHtml(k)} (${'$'}{grouped[k].length})</h3>${'$'}{rowsHtml}</div>`;
          }).join("");
          aisleBox.querySelectorAll("[data-toggle]").forEach(b =>
            b.addEventListener("click", () => toggleRecord(b.getAttribute("data-toggle")))
          );
        }
      }
    }

    // Flashcards interactive study view
    if (ARCHETYPE === "STUDY_CARDS") {
      renderFlashcard();
    }
  }

  function renderFlashcard() {
    const sideEl = document.getElementById("cardSide");
    const textEl = document.getElementById("cardText");
    const metaEl = document.getElementById("cardCounter");
    if (!sideEl || !textEl) return;
    if (!records.length) {
      sideEl.textContent = "READY TO STUDY";
      textEl.textContent = "Add your first flashcard in the Deck tab to start flipping!";
      if (metaEl) metaEl.textContent = "0 cards";
      return;
    }
    if (cardIndex >= records.length) cardIndex = 0;
    if (cardIndex < 0) cardIndex = records.length - 1;
    const item = records[cardIndex];
    const parts = getRowTitle(item).split("::");
    const front = (parts[0] || getRowTitle(item)).trim();
    const back = (parts[1] || "Tap 'Deck' to add a '::' answer, or recall it out loud!").trim();
    sideEl.textContent = cardFlipped ? "ANSWER (TAP TO FLIP)" : "QUESTION (TAP TO FLIP)";
    textEl.textContent = cardFlipped ? back : front;
    if (metaEl) metaEl.textContent = `Card ${'$'}{cardIndex + 1} of ${'$'}{records.length} • ${'$'}{getRowTag(item)}${'$'}{isDone(item) ? " • Mastered ✓" : ""}`;
  }

  function getFilteredRecords() {
    return records.filter(r => {
      if (activeFilter === "OPEN" && isDone(r)) return false;
      if (activeFilter === "DONE" && !isDone(r)) return false;
      if (activeFilter !== "ALL" && activeFilter !== "OPEN" && activeFilter !== "DONE") {
        if (getRowTag(r).toLowerCase() !== activeFilter.toLowerCase()) return false;
      }
      if (searchQuery) {
        const hay = (getRowTitle(r) + " " + getRowTag(r)).toLowerCase();
        if (!hay.includes(searchQuery.toLowerCase())) return false;
      }
      return true;
    });
  }

  function renderAll() {
    renderStats();
    renderItemList("mainItemList", getFilteredRecords());
    renderItemList("homeQuickList", records.slice(0, 4));
  }

  // Timer functions
  function updateTimerUi() {
    const readout = document.getElementById("timerReadout");
    const circle = document.getElementById("timerCircle");
    const btn = document.getElementById("timerStartBtn");
    if (!readout) return;
    const mins = Math.floor(timerRemainingSec / 60);
    const secs = timerRemainingSec % 60;
    readout.textContent = String(mins).padStart(2, "0") + ":" + String(secs).padStart(2, "0");
    if (circle) {
      const circumference = 2 * Math.PI * 78;
      const ratio = timerDurationSec > 0 ? (timerRemainingSec / timerDurationSec) : 0;
      circle.style.strokeDasharray = String(circumference);
      circle.style.strokeDashoffset = String(circumference * (1 - ratio));
    }
    if (btn) btn.textContent = timerInterval ? "Pause" : (timerRemainingSec < timerDurationSec ? "Resume" : "Start Focus");
  }

  function startPauseTimer() {
    if (timerInterval) {
      clearInterval(timerInterval);
      timerInterval = null;
      updateTimerUi();
      return;
    }
    if (timerRemainingSec <= 0) timerRemainingSec = timerDurationSec;
    timerInterval = setInterval(() => {
      timerRemainingSec--;
      if (timerRemainingSec <= 0) {
        clearInterval(timerInterval);
        timerInterval = null;
        timerRemainingSec = 0;
        const mins = Math.max(1, Math.round(timerDurationSec / 60));
        addRecord(`Completed ${'$'}{mins}m focus session`, "Focus", "Done");
        showToast("Focus session complete! Logged as a win.");
      }
      updateTimerUi();
    }, 1000);
    updateTimerUi();
  }

  // Wire navigation
  document.querySelectorAll(".nav-btn").forEach(btn => {
    btn.addEventListener("click", () => {
      const idx = btn.getAttribute("data-tab");
      document.querySelectorAll(".nav-btn").forEach(b => b.classList.toggle("active", b === btn));
      document.querySelectorAll(".tab-panel").forEach(p => p.classList.toggle("active", p.id === "tab-" + idx));
    });
  });

  // Theme toggle
  document.getElementById("themeToggleBtn")?.addEventListener("click", () => {
    document.body.classList.toggle("dark");
  });

  // Wire tags
  renderTagChips("tagChipRow");
  renderTagChips("homeTagChipRow");

  // Wire primary queue add form
  document.getElementById("addItemForm")?.addEventListener("submit", e => {
    e.preventDefault();
    const input = document.getElementById("itemTitleInput");
    if (!input) return;
    if (addRecord(input.value, selectedTag, "Open")) {
      input.value = "";
    }
  });

  // Wire home quick add (grocery / habit / general)
  document.getElementById("homeAddForm")?.addEventListener("submit", e => {
    e.preventDefault();
    const input = document.getElementById("homeItemInput");
    if (!input) return;
    if (addRecord(input.value, selectedTag, "Open")) {
      input.value = "";
    }
  });

  // Wire budget form
  document.getElementById("budgetForm")?.addEventListener("submit", e => {
    e.preventDefault();
    const amtEl = document.getElementById("budgetAmountInput");
    const noteEl = document.getElementById("budgetNoteInput");
    const amt = parseFloat(amtEl?.value || "0");
    const note = (noteEl?.value || "").trim() || selectedTag;
    if (isNaN(amt) || amt <= 0) {
      showToast("Enter an amount greater than 0");
      return;
    }
    if (addRecord("$" + amt.toFixed(2) + " — " + note, selectedTag, "Open")) {
      if (amtEl) amtEl.value = "";
      if (noteEl) noteEl.value = "";
    }
  });

  // Wire flashcard form
  document.getElementById("flashcardForm")?.addEventListener("submit", e => {
    e.preventDefault();
    const front = document.getElementById("cardFrontInput");
    const back = document.getElementById("cardBackInput");
    if (!front || !front.value.trim()) return;
    const combined = front.value.trim() + " :: " + (back?.value.trim() || "Review answer");
    if (addRecord(combined, selectedTag, "Open")) {
      front.value = "";
      if (back) back.value = "";
    }
  });

  // Flashcard controls
  document.getElementById("flashcardSurface")?.addEventListener("click", () => {
    cardFlipped = !cardFlipped;
    renderFlashcard();
  });
  document.getElementById("cardPrevBtn")?.addEventListener("click", () => {
    cardIndex--; cardFlipped = false; renderFlashcard();
  });
  document.getElementById("cardNextBtn")?.addEventListener("click", () => {
    cardIndex++; cardFlipped = false; renderFlashcard();
  });
  document.getElementById("cardMasterBtn")?.addEventListener("click", () => {
    if (!records.length) return;
    toggleRecord(records[cardIndex].id);
  });

  // Mood quick check-in buttons
  document.querySelectorAll("[data-mood]").forEach(btn => {
    btn.addEventListener("click", () => {
      const mood = btn.getAttribute("data-mood");
      selectedTag = mood;
      addRecord("Mood check-in: " + mood, mood, "Done");
    });
  });

  // Quick win button (ADHD)
  document.getElementById("quickWinBtn")?.addEventListener("click", () => {
    addRecord("Small win logged!", "Gentle", "Done");
  });

  // Timer controls
  document.getElementById("timerStartBtn")?.addEventListener("click", startPauseTimer);
  document.getElementById("timerResetBtn")?.addEventListener("click", () => {
    if (timerInterval) { clearInterval(timerInterval); timerInterval = null; }
    timerRemainingSec = timerDurationSec;
    updateTimerUi();
  });
  document.querySelectorAll("[data-mins]").forEach(btn => {
    btn.addEventListener("click", () => {
      const mins = parseInt(btn.getAttribute("data-mins"), 10) || 10;
      if (timerInterval) { clearInterval(timerInterval); timerInterval = null; }
      timerDurationSec = mins * 60;
      timerRemainingSec = timerDurationSec;
      document.querySelectorAll("[data-mins]").forEach(b => b.classList.toggle("active", b === btn));
      updateTimerUi();
    });
  });

  // Filters & search
  document.querySelectorAll("[data-filter]").forEach(btn => {
    btn.addEventListener("click", () => {
      activeFilter = btn.getAttribute("data-filter");
      document.querySelectorAll("[data-filter]").forEach(b => b.classList.toggle("active", b === btn));
      renderAll();
    });
  });
  document.getElementById("filterSearchInput")?.addEventListener("input", e => {
    searchQuery = e.target.value || "";
    renderAll();
  });
  document.getElementById("clearDoneBtn")?.addEventListener("click", clearDone);

  // Offline RAG AI Search
  document.getElementById("aiSearchForm")?.addEventListener("submit", e => {
    e.preventDefault();
    const input = document.getElementById("aiQueryInput");
    const out = document.getElementById("aiResultBox");
    if (!input || !out) return;
    const q = input.value.trim();
    if (!q) return;
    if (hasBridge) {
      out.style.display = "block";
      out.textContent = "Searching local notes offline...";
      try {
        const answer = window.ForgeLocal.searchNotes(q, COLLECTION);
        out.textContent = answer || "No matching local notes found yet.";
      } catch (err) {
        out.textContent = "Offline search ready — add notes in ForgeLocal's Data tab to ground answers.";
      }
    } else {
      const matches = records.filter(r => getRowTitle(r).toLowerCase().includes(q.toLowerCase()));
      out.style.display = "block";
      out.textContent = matches.length
        ? "Local matches (" + matches.length + "):\n" + matches.map(m => "• " + getRowTitle(m)).join("\n")
        : "No local matches found for '" + q + "'.";
    }
  });

  updateTimerUi();
  loadRecords();
})();
</script>
</body>
</html>
""".trimIndent()
    }

    private fun buildAdhdFocusTabMarkup(tipTitle: String, tipBody: String): String = """
      <div class="card">
        <div class="row-between">
          <h2>Calm Focus Timer</h2>
          <button type="button" class="chip" id="quickWinBtn">+1 Small Win</button>
        </div>
        <div class="timer-wrap">
          <div class="timer-ring">
            <svg width="176" height="176" viewBox="0 0 176 176">
              <circle cx="88" cy="88" r="78" fill="none" stroke="var(--surface-soft)" stroke-width="11" />
              <circle id="timerCircle" cx="88" cy="88" r="78" fill="none" stroke="var(--primary)" stroke-width="11" stroke-linecap="round" />
            </svg>
            <div style="text-align:center;">
              <div id="timerReadout" class="timer-readout">10:00</div>
              <div class="timer-sub">Zero distractions</div>
            </div>
          </div>
          <div class="chip-row" style="justify-content:center;">
            <button type="button" class="chip" data-mins="5">5m</button>
            <button type="button" class="chip active" data-mins="10">10m</button>
            <button type="button" class="chip" data-mins="15">15m</button>
            <button type="button" class="chip" data-mins="25">25m</button>
          </div>
          <div class="row" style="width:100%;margin-top:6px;">
            <button type="button" class="btn btn-full" id="timerStartBtn">Start Focus</button>
            <button type="button" class="btn btn-soft" id="timerResetBtn">Reset</button>
          </div>
        </div>
      </div>

      <div class="card">
        <h2>Today's Progress</h2>
        <div class="stats-grid">
          <div class="stat-box"><span class="stat-val" id="statOpen">0</span><span class="stat-lbl">Up Next</span></div>
          <div class="stat-box"><span class="stat-val" id="statDone">0</span><span class="stat-lbl">Wins</span></div>
          <div class="stat-box"><span class="stat-val" id="statTotal">0</span><span class="stat-lbl">Total</span></div>
        </div>
        <div class="progress-track"><div class="progress-fill" id="progressFill" style="width:0%"></div></div>
        <p class="muted" id="progressLabel" style="margin-top:6px;">Ready for your first step</p>
      </div>

      <div class="card">
        <h3>$tipTitle</h3>
        <p class="muted">$tipBody</p>
      </div>
    """.trimIndent()

    private fun buildBudgetOverviewMarkup(tipTitle: String, tipBody: String): String = """
      <div class="card card-hero">
        <p class="muted">Total Logged Spending</p>
        <div id="budgetTotal" style="font-size:36px;font-weight:800;margin:4px 0;">$0.00</div>
        <p class="muted" id="budgetCount">0 entries • 100% private offline</p>
      </div>
      <div class="card">
        <h2>Spending by Category</h2>
        <div id="budgetChart"></div>
      </div>
      <div class="card">
        <h3>$tipTitle</h3>
        <p class="muted">$tipBody</p>
      </div>
    """.trimIndent()

    private fun buildBudgetLogFormMarkup(): String = """
      <div class="card">
        <h2>Log New Expense</h2>
        <p class="muted" style="margin-bottom:10px;">Saves straight to your private local SQLite ledger.</p>
        <form id="budgetForm" style="display:flex;flex-direction:column;gap:10px;">
          <input id="budgetAmountInput" class="field" type="number" step="0.01" min="0" placeholder="Amount (e.g. 14.50)" required />
          <input id="budgetNoteInput" class="field" type="text" placeholder="What was it for? (e.g. Coffee & pastry)" />
          <div id="tagChipRow" class="chip-row"></div>
          <button type="submit" class="btn btn-full">Save Expense</button>
        </form>
      </div>
      <div class="card">
        <h2>Recent Entries</h2>
        <div id="homeQuickList" class="item-list"></div>
      </div>
    """.trimIndent()

    private fun buildBudgetHistoryMarkup(): String = """
      <div class="card">
        <div class="row-between">
          <h2>Expense History</h2>
          <button type="button" class="chip" id="clearDoneBtn">Clear Checked</button>
        </div>
        <input id="filterSearchInput" class="field" style="margin:10px 0;" type="search" placeholder="Search expenses..." />
        <div class="chip-row">
          <button type="button" class="chip active" data-filter="ALL">All</button>
          <button type="button" class="chip" data-filter="Food">Food</button>
          <button type="button" class="chip" data-filter="Bills">Bills</button>
          <button type="button" class="chip" data-filter="Home">Home</button>
        </div>
        <div id="mainItemList" class="item-list"></div>
      </div>
    """.trimIndent()

    private fun buildHrHubMarkup(tipTitle: String, tipBody: String): String = """
      <div class="card card-hero">
        <p class="muted">Offline Team Operations</p>
        <h2 style="font-size:22px;margin:4px 0;">Workspace Overview</h2>
        <p class="muted" id="progressLabel">Ready for your first record</p>
        <div class="progress-track" style="background:rgba(255,255,255,0.2);"><div class="progress-fill" id="progressFill" style="width:0%;background:#fff;"></div></div>
      </div>
      <div class="card">
        <div class="stats-grid">
          <div class="stat-box"><span class="stat-val" id="statOpen">0</span><span class="stat-lbl">Open</span></div>
          <div class="stat-box"><span class="stat-val" id="statDone">0</span><span class="stat-lbl">Completed</span></div>
          <div class="stat-box"><span class="stat-val" id="statTotal">0</span><span class="stat-lbl">Total</span></div>
        </div>
      </div>
      <div class="card">
        <h2>Latest Team Records</h2>
        <div id="homeQuickList" class="item-list"></div>
      </div>
      <div class="card">
        <h3>$tipTitle</h3>
        <p class="muted">$tipBody</p>
      </div>
    """.trimIndent()

    private fun buildGroceryListTabMarkup(): String = """
      <div class="card">
        <div class="row-between">
          <h2>Shopping Progress</h2>
          <button type="button" class="chip" id="clearDoneBtn">Clear Checked</button>
        </div>
        <div class="progress-track"><div class="progress-fill" id="progressFill" style="width:0%"></div></div>
        <p class="muted" id="progressLabel" style="margin-top:6px;">0 items checked</p>
      </div>
      <div class="card">
        <h2>Quick Add Item</h2>
        <form id="homeAddForm" style="display:flex;flex-direction:column;gap:8px;">
          <input id="homeItemInput" class="field" type="text" placeholder="e.g., Oat milk, Spinach, Pasta..." required />
          <div id="homeTagChipRow" class="chip-row"></div>
          <button type="submit" class="btn btn-full">Add to List</button>
        </form>
      </div>
      <div class="card">
        <h2>Your List</h2>
        <div id="mainItemList" class="item-list"></div>
      </div>
    """.trimIndent()

    private fun buildGroceryAisleMarkup(): String = """
      <div id="aisleGroups" style="display:flex;flex-direction:column;gap:12px;"></div>
    """.trimIndent()

    private fun buildStudyFlashcardTabMarkup(tipTitle: String, tipBody: String): String = """
      <div class="card">
        <div class="row-between" style="margin-bottom:10px;">
          <h2>Interactive Flashcards</h2>
          <span class="muted" id="cardCounter">0 cards</span>
        </div>
        <div id="flashcardSurface" class="flashcard" role="button" tabindex="0">
          <div id="cardSide" class="flashcard-side">QUESTION (TAP TO FLIP)</div>
          <div id="cardText" class="flashcard-text">Add your first flashcard in the Deck tab!</div>
        </div>
        <div class="row" style="margin-top:12px;">
          <button type="button" class="btn btn-soft" id="cardPrevBtn" style="flex:1;">← Prev</button>
          <button type="button" class="btn btn-accent" id="cardMasterBtn" style="flex:1.2;">Mastered ✓</button>
          <button type="button" class="btn btn-soft" id="cardNextBtn" style="flex:1;">Next →</button>
        </div>
      </div>
      <div class="card">
        <div class="stats-grid">
          <div class="stat-box"><span class="stat-val" id="statOpen">0</span><span class="stat-lbl">Learning</span></div>
          <div class="stat-box"><span class="stat-val" id="statDone">0</span><span class="stat-lbl">Mastered</span></div>
          <div class="stat-box"><span class="stat-val" id="statTotal">0</span><span class="stat-lbl">Deck Size</span></div>
        </div>
        <div class="progress-track"><div class="progress-fill" id="progressFill" style="width:0%"></div></div>
      </div>
      <div class="card"><h3>$tipTitle</h3><p class="muted">$tipBody</p></div>
    """.trimIndent()

    private fun buildStudyDeckMarkup(): String = """
      <div class="card">
        <h2>Create Flashcard</h2>
        <form id="flashcardForm" style="display:flex;flex-direction:column;gap:10px;">
          <input id="cardFrontInput" class="field" type="text" placeholder="Front: Question or term..." required />
          <input id="cardBackInput" class="field" type="text" placeholder="Back: Answer or explanation..." />
          <div id="tagChipRow" class="chip-row"></div>
          <button type="submit" class="btn btn-full">Save Card to Deck</button>
        </form>
      </div>
      <div class="card">
        <h2>All Study Cards</h2>
        <div id="mainItemList" class="item-list"></div>
      </div>
    """.trimIndent()

    private fun buildHabitMoodTabMarkup(tipTitle: String, tipBody: String): String = """
      <div class="card">
        <h2>How are you feeling right now?</h2>
        <p class="muted">Tap once to log a private mood check-in.</p>
        <div class="mood-grid">
          <button type="button" class="btn btn-soft" data-mood="Calm">🌿 Calm</button>
          <button type="button" class="btn btn-soft" data-mood="Good">☀️ Good</button>
          <button type="button" class="btn btn-soft" data-mood="Grateful">✨ Grateful</button>
          <button type="button" class="btn btn-soft" data-mood="Low Energy">🌙 Low Energy</button>
        </div>
      </div>
      <div class="card">
        <h2>Daily Reflection</h2>
        <form id="homeAddForm" style="display:flex;flex-direction:column;gap:10px;">
          <input id="homeItemInput" class="field" type="text" placeholder="Write a gentle note or habit win..." required />
          <div id="homeTagChipRow" class="chip-row"></div>
          <button type="submit" class="btn btn-full">Save Check-In</button>
        </form>
      </div>
      <div class="card">
        <div class="stats-grid">
          <div class="stat-box"><span class="stat-val" id="statOpen">0</span><span class="stat-lbl">Open</span></div>
          <div class="stat-box"><span class="stat-val" id="statDone">0</span><span class="stat-lbl">Wins</span></div>
          <div class="stat-box"><span class="stat-val" id="statTotal">0</span><span class="stat-lbl">Check-Ins</span></div>
        </div>
      </div>
      <div class="card"><h3>$tipTitle</h3><p class="muted">$tipBody</p></div>
    """.trimIndent()

    private fun buildGeneralHomeMarkup(hasTimer: Boolean, tipTitle: String, tipBody: String): String = buildString {
        if (hasTimer) {
            append(buildAdhdFocusTabMarkup(tipTitle, tipBody))
        } else {
            append(
                """
                <div class="card card-hero">
                  <p class="muted">Live Offline Workspace</p>
                  <h2 style="font-size:22px;margin:4px 0;">Today's Snapshot</h2>
                  <p class="muted" id="progressLabel">Ready for your first entry</p>
                  <div class="progress-track" style="background:rgba(255,255,255,0.22);"><div class="progress-fill" id="progressFill" style="width:0%;background:#fff;"></div></div>
                </div>
                <div class="card">
                  <div class="stats-grid">
                    <div class="stat-box"><span class="stat-val" id="statOpen">0</span><span class="stat-lbl">Active</span></div>
                    <div class="stat-box"><span class="stat-val" id="statDone">0</span><span class="stat-lbl">Done</span></div>
                    <div class="stat-box"><span class="stat-val" id="statTotal">0</span><span class="stat-lbl">Total</span></div>
                  </div>
                </div>
                <div class="card">
                  <h2>Quick Add</h2>
                  <form id="homeAddForm" style="display:flex;flex-direction:column;gap:8px;">
                    <input id="homeItemInput" class="field" type="text" placeholder="Type something to save offline..." required />
                    <div id="homeTagChipRow" class="chip-row"></div>
                    <button type="submit" class="btn btn-full">Save Entry</button>
                  </form>
                </div>
                <div class="card">
                  <h2>Recent Saved Items</h2>
                  <div id="homeQuickList" class="item-list"></div>
                </div>
                <div class="card"><h3>$tipTitle</h3><p class="muted">$tipBody</p></div>
                """.trimIndent()
            )
        }
    }

    private fun buildInteractiveQueueTabMarkup(archetype: GeneratedAppArchetype): String {
        val placeholder = when (archetype) {
            GeneratedAppArchetype.ADHD_FOCUS -> "Capture a task, brain dump, or small win..."
            GeneratedAppArchetype.HR_HUB -> "Log onboarding task, PTO request, or team note..."
            GeneratedAppArchetype.HABIT_JOURNAL -> "Add a habit or journal entry..."
            else -> "Add a new entry..."
        }
        return """
          <div class="card">
            <h2>Add New Entry</h2>
            <form id="addItemForm" style="display:flex;flex-direction:column;gap:8px;">
              <input id="itemTitleInput" class="field" type="text" placeholder="$placeholder" required />
              <div id="tagChipRow" class="chip-row"></div>
              <button type="submit" class="btn btn-full">Save Offline</button>
            </form>
          </div>
          <div class="card">
            <div class="row-between">
              <h2>Saved Items</h2>
              <button type="button" class="chip" id="clearDoneBtn">Clear Done</button>
            </div>
            <input id="filterSearchInput" class="field" style="margin:10px 0 4px;" type="search" placeholder="Filter saved items..." />
            <div class="chip-row">
              <button type="button" class="chip active" data-filter="ALL">All</button>
              <button type="button" class="chip" data-filter="OPEN">Open</button>
              <button type="button" class="chip" data-filter="DONE">Done</button>
            </div>
            <div id="mainItemList" class="item-list"></div>
          </div>
        """.trimIndent()
    }

    private fun buildOfflineAiSearchTabMarkup(archetype: GeneratedAppArchetype): String {
        val heading = when (archetype) {
            GeneratedAppArchetype.HR_HUB -> "Private HR Policy & Notes Search"
            GeneratedAppArchetype.STUDY_CARDS -> "Offline Study Q&A Helper"
            GeneratedAppArchetype.GROCERY -> "Private Recipe & Notes Search"
            else -> "Search Your Private Notes Offline"
        }
        return """
          <div class="card">
            <h2>$heading</h2>
            <p class="muted" style="margin-bottom:10px;">Searches your encrypted on-device vector notes with zero internet.</p>
            <form id="aiSearchForm" style="display:flex;flex-direction:column;gap:10px;">
              <input id="aiQueryInput" class="field" type="text" placeholder="Ask a question about your saved notes..." required />
              <button type="submit" class="btn btn-full">Search Offline Notes</button>
            </form>
            <div id="aiResultBox" class="ai-box" style="display:none;"></div>
          </div>
        """.trimIndent()
    }

    private fun escapeHtml(raw: String): String = raw
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&#39;")

    private fun escapeJs(raw: String): String = raw
        .replace("\\", "\\\\")
        .replace("\"", "\\\"")
        .replace("\n", " ")
        .replace("\r", " ")
}
