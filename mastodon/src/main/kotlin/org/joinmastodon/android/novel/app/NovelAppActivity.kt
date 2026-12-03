package org.joinmastodon.android.novel.app

import org.joinmastodon.android.R
import androidx.compose.ui.res.stringResource

import android.content.Context
import android.content.Intent
import android.graphics.Color as AndroidColor
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.navigationevent.NavigationEventDispatcher
import androidx.navigationevent.NavigationEventDispatcherOwner
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import me.grishka.appkit.FragmentStackActivity
import org.joinmastodon.android.GlobalUserPreferences
import org.joinmastodon.android.api.session.AccountSessionManager
import org.joinmastodon.android.fragments.ComposeFragment
import org.joinmastodon.android.fragments.settings.BabyVerificationFragment
import org.joinmastodon.android.novel.app.design.NovelIcons
import org.joinmastodon.android.novel.app.design.NovelTheme
import org.joinmastodon.android.novel.app.editor.NovelCreationActivity
import org.joinmastodon.android.novel.app.editor.NovelReaderActivity
import org.joinmastodon.android.novel.app.editor.listLocalWorks
import org.joinmastodon.android.novel.app.models.Author
import org.joinmastodon.android.novel.app.models.Work
import org.joinmastodon.android.ui.compose.navigation.ViewBitmapBackdrop
import org.joinmastodon.android.ui.compose.navigation.liquid.IosLiquidGlassNavigationBar
import org.joinmastodon.android.ui.views.BackdropCaptureFrameLayout
import org.joinmastodon.android.ui.utils.LiquidGlassCompatibility
import org.joinmastodon.android.ui.compose.ui.LocalColorMode
import org.joinmastodon.android.ui.utils.UiUtils
import top.yukonga.miuix.kmp.basic.NavigationItem
import top.yukonga.miuix.kmp.blur.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController
import top.yukonga.miuix.kmp.theme.darkColorScheme
import top.yukonga.miuix.kmp.theme.lightColorScheme

internal val LocalNovelAccount = staticCompositionLocalOf { "" }
internal val LocalNovelBottomPadding = staticCompositionLocalOf { 0.dp }

/** Rebuilt public novel UI. Legacy private data and document compatibility stay in their own hosts. */
class NovelAppActivity : ComponentActivity(), NavigationEventDispatcherOwner {
    private var model: NovelAppViewModel? = null
    private var accountId: String? = null
    private var externalDetailRoot = false
    private var entryWorkId: String? = null
    private var pendingNavigation: Bundle? = null
    private var restoringNavigation = false
    override val navigationEventDispatcher = NavigationEventDispatcher { goBack() }

    override fun onCreate(savedInstanceState: Bundle?) {
        val account = intent.getStringExtra(EXTRA_ACCOUNT)?.takeIf { it.isNotBlank() }
        val session = account?.let { AccountSessionManager.getInstance().tryGetAccount(it) }
        UiUtils.setUserPreferredTheme(this, session)
        super.onCreate(savedInstanceState)
        if (account == null || session == null) { finish(); return }
        accountId = account
        externalDetailRoot = savedInstanceState?.getBoolean(org.joinmastodon.android.ui.seamless.SeamlessTransitions.DETAIL_ENTRY)
            ?: intent.getBooleanExtra(org.joinmastodon.android.ui.seamless.SeamlessTransitions.DETAIL_ENTRY, false)
        entryWorkId = intent.getStringExtra(EXTRA_WORK_ID)?.takeIf { it.isNotBlank() }
        // Keep the bounded descriptor while unlock is pending, even if Android saves us again.
        pendingNavigation = savedInstanceState?.getBundle(NOVEL_NAVIGATION_STATE)?.takeIf {
            restoreNovelAppNavigation(it, account, intent, externalDetailRoot) != null
        } ?: if (savedInstanceState == null) pendingNovelAppNavigation(account, intent, externalDetailRoot) else null
        restoringNavigation = savedInstanceState != null
        intent.removeExtra(org.joinmastodon.android.ui.seamless.SeamlessTransitions.DETAIL_ENTRY)
        if (externalDetailRoot && savedInstanceState == null) org.joinmastodon.android.ui.seamless.SeamlessTransitions.attach(this, account, entryWorkId)
        org.joinmastodon.android.security.AppSecurity.runAfterUnlock(this) {
        if (AccountSessionManager.getInstance().tryGetAccount(account) !== session || AccountSessionManager.getInstance().lastActiveAccountID != account || isFinishing || isDestroyed) { finish(); return@runAfterUnlock }
        val vm = ViewModelProvider(this, object : ViewModelProvider.Factory {
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                @Suppress("UNCHECKED_CAST")
                return NovelAppViewModel(
                    { id -> NovelRepository(NovelAppApi(checkNotNull(AccountSessionManager.getInstance().tryGetAccount(id)))) },
                    PreferenceNovelSearchHistory(applicationContext),
                    { id -> id == accountId && AccountSessionManager.getInstance().tryGetAccount(id) != null },
                    { id -> listLocalWorks(applicationContext, id) },
                ) as T
            }
        })[NovelAppViewModel::class.java]
        model = vm
        val self = session.self
        bindNovelAppEntry(vm, account, Author(self.id.toLongOrNull() ?: 0, self.username.orEmpty(), self.displayName.orEmpty(), self.avatar.orEmpty(), self.url.orEmpty()), intent, externalDetailRoot, pendingNavigation, restoringNavigation)
        pendingNavigation = null
        enableEdgeToEdge(SystemBarStyle.auto(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT) { UiUtils.isDarkTheme() }, SystemBarStyle.auto(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT) { UiUtils.isDarkTheme() })
        setContent {
            CompositionLocalProvider(LocalNavigationEventDispatcherOwner provides this, LocalNovelAccount provides account) {
                NovelTheme(account) {
                    val state by vm.state.collectAsState()
                    BackHandler(
                        enabled = shouldHandleNovelAppBack(Build.VERSION.SDK_INT, state.pages, externalDetailRoot),
                        onBack = ::goBack,
                    )
                    NovelAppContent(state, vm, GlobalUserPreferences.isIosLiquidNavigationEnabled(), ::goBack,
                        onRead = { work, chapter -> startActivity(NovelReaderActivity.intent(this, account, work.id, chapter)) },
                        onCreate = { work, local, mode -> startActivity(NovelCreationActivity.intent(this, account, work, local, mode)) },
                        onVerify = { openAccountAction("verify") }, onPost = { openAccountAction("post") },
                        onShareWork = { shareWork(it) }, onShareAuthor = { shareText(listOf(it.author.name, "@${it.author.username}", it.author.url.takeIf { url -> url.startsWith("https://") }.orEmpty()).filter { part -> part.isNotBlank() }.joinToString("\n")) },
                        onMessage = { message -> message.workId?.let { id ->
                            if (message.category == "updates" && message.chapterId != null) startActivity(NovelReaderActivity.intent(this, account, id, message.chapterId))
                            else if (message.category == "system") { vm.navigate(NovelPage.Creator); vm.navigate(NovelPage.OwnerWorks) }
                            else vm.openWork(id)
                        } },
                    )
                }
            }
        }
        val chapter = intent.getStringExtra(EXTRA_CHAPTER_ID)?.takeIf { it.isNotBlank() }
        val work = intent.getStringExtra(EXTRA_WORK_ID)?.takeIf { it.isNotBlank() }
        if (savedInstanceState == null && chapter != null && work != null) startActivity(NovelReaderActivity.intent(this, account, work, chapter))
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean(org.joinmastodon.android.ui.seamless.SeamlessTransitions.DETAIL_ENTRY, externalDetailRoot)
        val navigation = model?.state?.value?.let { saveNovelAppNavigation(it, intent, externalDetailRoot) } ?: pendingNavigation
        if (navigation != null) outState.putBundle(NOVEL_NAVIGATION_STATE, Bundle(navigation))
        super.onSaveInstanceState(outState)
    }
    override fun finish() {
        org.joinmastodon.android.ui.seamless.SeamlessTransitions.beforeFinish(this)
        super.finish()
    }
    override fun onDestroy() {
        org.joinmastodon.android.ui.seamless.SeamlessTransitions.protectedContent(this)
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        val id = accountId ?: return
        if (AccountSessionManager.getInstance().tryGetAccount(id) == null) { model?.unbindAccount(); finish() }
        else model?.refresh() // Includes fresh, account-scoped device manuscripts on return from the editor.
    }
    private fun goBack() {
        val pages = model?.state?.value?.pages
        if (externalDetailRoot && pages?.size == 2 && pages.last() == entryWorkId?.let(NovelPage::Detail)) { finish(); return }
        if (model?.back() != true) finish()
    }
    private fun openAccountAction(action: String) { accountId?.let { startActivity(NovelAccountActionActivity.intent(this, it, action)) } }
    private fun shareWork(work: Work) { shareText(listOf("《${work.title}》 · ${work.displayAuthorName(this)}", work.description, getString(R.string.novel_en_share_signature)).filter { it.isNotBlank() }.joinToString("\n\n")) }
    private fun shareText(text: String) { startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), getString(R.string.novel_en_share))) }

    companion object {
        const val EXTRA_ACCOUNT = "account"
        const val EXTRA_WORK_ID = "work_id"
        const val EXTRA_CHAPTER_ID = "chapter_id"
        const val EXTRA_CREATOR = "creator_center"
        @JvmStatic fun creatorIntent(context: Context, accountId: String): Intent =
            intent(context, accountId).putExtra(EXTRA_CREATOR, true)
        @JvmStatic @JvmOverloads fun intent(context: Context, accountId: String, workId: String? = null, chapterId: String? = null): Intent {
            require(accountId.isNotBlank())
            return Intent(context, NovelAppActivity::class.java).putExtra(EXTRA_ACCOUNT, accountId).putExtra(EXTRA_WORK_ID, workId).putExtra(EXTRA_CHAPTER_ID, chapterId)
        }
    }
}

internal const val NOVEL_NAVIGATION_STATE = "novel_navigation_v1"
private const val NOVEL_NAVIGATION_MAX_PAGES = 32

private fun Intent.novelWorkEntry() = getStringExtra(NovelAppActivity.EXTRA_WORK_ID)?.takeIf { it.isNotBlank() }
private fun Intent.novelChapterEntry() = getStringExtra(NovelAppActivity.EXTRA_CHAPTER_ID)?.takeIf { it.isNotBlank() }
private fun NovelPage.isRoot() = this == NovelPage.Store || this == NovelPage.Shelf || this == NovelPage.Creator
private fun validNovelPageId(id: String) = id.isNotBlank() && id.length <= 256 && id.none { it.isISOControl() }

// Shelf/Creator still go to Store. Shared-view entries still need goBack()/finish() for their return transition.
internal fun shouldHandleNovelAppBack(sdk: Int, pages: List<NovelPage>, externalDetailRoot: Boolean): Boolean =
    sdk < Build.VERSION_CODES.TIRAMISU || externalDetailRoot || pages.singleOrNull() != NovelPage.Store

/** Only navigation identifiers are persisted, never bodies, drafts, eligibility or server results. */
internal fun saveNovelAppNavigation(state: NovelAppState, entry: Intent, externalDetailRoot: Boolean): Bundle? {
    if (state.accountId.isBlank() || state.accountId != entry.getStringExtra(NovelAppActivity.EXTRA_ACCOUNT)
        || state.pages.size !in 1..NOVEL_NAVIGATION_MAX_PAGES || !state.pages.first().isRoot()
        || state.pages.drop(1).any { it.isRoot() }) return null
    val pages = ArrayList<String>()
    for (page in state.pages) {
        pages += when (page) {
            NovelPage.Store -> "store"
            NovelPage.Shelf -> "shelf"
            NovelPage.Creator -> "creator"
            NovelPage.Search -> "search"
            NovelPage.AllWorks -> "all"
            NovelPage.Messages -> "messages"
            NovelPage.Statistics -> "statistics"
            NovelPage.OwnerWorks -> "owner"
            is NovelPage.Detail -> if (validNovelPageId(page.workId)) "detail:${page.workId}" else return null
            is NovelPage.Chapters -> if (validNovelPageId(page.workId)) "chapters:${page.workId}" else return null
            is NovelPage.Comments -> if (validNovelPageId(page.workId)) "comments:${page.workId}" else return null
            is NovelPage.AuthorProfile -> if (page.authorId > 0) "author:${page.authorId}" else return null
        }
    }
    return Bundle().apply {
        putInt("version", 1)
        putString("account", state.accountId)
        putString("entry_work", entry.novelWorkEntry())
        putString("entry_chapter", entry.novelChapterEntry())
        putBoolean("entry_external", externalDetailRoot)
        putBoolean("entry_creator", entry.getBooleanExtra(NovelAppActivity.EXTRA_CREATOR, false))
        putStringArrayList("pages", pages)
    }
}

/** Reject foreign accounts/entries, unknown routes and oversized stacks as a whole. Rebuilding
 * these typed destinations still uses the VM's ordinary session-fenced loads and qualification UI. */
internal fun restoreNovelAppNavigation(saved: Bundle?, account: String, entry: Intent, externalDetailRoot: Boolean): List<NovelPage>? {
    if (saved == null || saved.getInt("version") != 1 || saved.getString("account") != account
        || entry.getStringExtra(NovelAppActivity.EXTRA_ACCOUNT) != account
        || saved.getString("entry_work") != entry.novelWorkEntry()
        || saved.getString("entry_chapter") != entry.novelChapterEntry()
        || saved.getBoolean("entry_external") != externalDetailRoot
        || saved.getBoolean("entry_creator") != entry.getBooleanExtra(NovelAppActivity.EXTRA_CREATOR, false)) return null
    val encoded = saved.getStringArrayList("pages") ?: return null
    if (encoded.size !in 1..NOVEL_NAVIGATION_MAX_PAGES) return null
    val pages = ArrayList<NovelPage>()
    for (route in encoded) {
        if (route == null || route.length > 288) return null
        pages += when (route) {
            "store" -> NovelPage.Store
            "shelf" -> NovelPage.Shelf
            "creator" -> NovelPage.Creator
            "search" -> NovelPage.Search
            "all" -> NovelPage.AllWorks
            "messages" -> NovelPage.Messages
            "statistics" -> NovelPage.Statistics
            "owner" -> NovelPage.OwnerWorks
            else -> {
                val id = route.substringAfter(':', "")
                if (!validNovelPageId(id)) return null
                when (route.substringBefore(':')) {
                    "detail" -> NovelPage.Detail(id)
                    "chapters" -> NovelPage.Chapters(id)
                    "comments" -> NovelPage.Comments(id)
                    "author" -> NovelPage.AuthorProfile(id.toLongOrNull()?.takeIf { it > 0 } ?: return null)
                    else -> return null
                }
            }
        }
    }
    return pages.takeIf { it.first().isRoot() && it.drop(1).none(NovelPage::isRoot) }
}

/** Snapshot an entry not yet delivered because unlock is pending. This saves its intended route,
 * rather than later treating a restored Activity as a new shortcut invocation. */
internal fun pendingNovelAppNavigation(account: String, entry: Intent, externalDetailRoot: Boolean): Bundle? {
    val work = entry.novelWorkEntry()
    val pages = when {
        work != null -> listOf(NovelPage.Store, NovelPage.Detail(work))
        !externalDetailRoot && entry.getBooleanExtra(NovelAppActivity.EXTRA_CREATOR, false) -> listOf(NovelPage.Creator)
        else -> listOf(NovelPage.Store)
    }
    return saveNovelAppNavigation(NovelAppState(accountId = account, pages = pages), entry, externalDetailRoot)
}

/** Run only after the host's unlock/current-session gate. Retained navigation wins on rotation;
 * after process death, a validated account/entry-scoped descriptor wins over the original shortcut. */
internal fun bindNovelAppEntry(vm: NovelAppViewModel, account: String, self: Author, entry: Intent, externalDetailRoot: Boolean,
    savedNavigation: Bundle? = null, restoring: Boolean = false) {
    val freshAccount = vm.state.value.accountId != account
    val work = entry.novelWorkEntry()
    vm.bindAccount(account, self, work)
    if (!freshAccount) return
    val restored = restoreNovelAppNavigation(savedNavigation, account, entry, externalDetailRoot)
    if (restored != null) {
        restored.forEach(vm::navigate)
    } else if (!restoring && savedNavigation == null && work == null && !externalDetailRoot
        && entry.getBooleanExtra(NovelAppActivity.EXTRA_CREATOR, false)) {
        vm.navigate(NovelPage.Creator)
    }
}

/** Private native FragmentStack host for the real verification and compose flows. */
class NovelAccountActionActivity : FragmentStackActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        val account = intent.getStringExtra("account")?.takeIf { it.isNotBlank() }
        val session = account?.let { AccountSessionManager.getInstance().tryGetAccount(it) }
        UiUtils.setUserPreferredTheme(this, session)
        super.onCreate(savedInstanceState)
        if (account == null || session == null) { finish(); return }
        if (savedInstanceState != null) return
        val args = Bundle().apply { putString("account", account) }
        val fragment = when (intent.getStringExtra("action")) {
            "verify" -> BabyVerificationFragment().apply { arguments = args }
            "post" -> ComposeFragment().apply { arguments = args }
            else -> { finish(); return }
        }
        showFragment(fragment)
    }
    companion object {
        internal fun intent(context: Context, accountId: String, action: String): Intent {
            require(accountId.isNotBlank() && action in setOf("verify", "post"))
            return Intent(context, NovelAccountActionActivity::class.java).putExtra("account", accountId).putExtra("action", action)
        }
    }
}

@Composable internal fun NovelAppContent(
    state: NovelAppState, vm: NovelAppViewModel, liquid: Boolean, onBack: () -> Unit,
    onRead: (Work, String?) -> Unit, onCreate: (String?, String?, String) -> Unit,
    onVerify: () -> Unit, onPost: () -> Unit,
    onShareWork: (Work) -> Unit, onShareAuthor: (org.joinmastodon.android.novel.app.models.AuthorPage) -> Unit,
    onMessage: (org.joinmastodon.android.novel.app.models.Message) -> Unit,
) {
    val roots = listOf(NovelPage.Store, NovelPage.Shelf, NovelPage.Creator)
    val root = state.page in roots
    val backdrop = remember { ViewBitmapBackdrop() }
    val density = LocalDensity.current
    var navigationHeight by remember { mutableIntStateOf(0) }
    val inset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    // The outer host owns top/horizontal insets. The navigation owns its bottom inset once;
    // page lists reserve the measured overlay, not an additional fixed 96dp plus system bars.
    Box(Modifier.fillMaxSize().background(NovelTheme.colors.background)
        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
        NovelCapturedPage(backdrop, liquid && root, if (root) navigationHeight + with(density) { 40.dp.roundToPx() } else 0,
            Modifier.fillMaxSize().then(if (!root) Modifier.navigationBarsPadding().imePadding() else Modifier)) {
            CompositionLocalProvider(LocalNovelBottomPadding provides if (root) with(density) { navigationHeight.toDp() } else 0.dp) {
                key(state.page) {
                    when (val page = state.page) {
                        NovelPage.Store -> NovelStoreScreen(state, vm, onBack)
                        NovelPage.Shelf -> NovelShelfScreen(state, vm, onBack, onRead)
                        NovelPage.Creator -> NovelCreatorScreen(state, vm, onBack, onCreate, onVerify, onPost)
                        NovelPage.Search -> NovelSearchScreen(state, vm, onBack)
                        NovelPage.AllWorks -> NovelAllWorksScreen(state, vm, onBack)
                        is NovelPage.Detail -> NovelDetailScreen(state, vm, onBack, onRead, onShareWork)
                        is NovelPage.Chapters -> NovelChaptersScreen(state, vm, onBack, onRead)
                        is NovelPage.AuthorProfile -> NovelAuthorScreen(state, vm, onBack, onShareAuthor)
                        NovelPage.Messages -> NovelMessagesScreen(state, vm, onBack, onMessage)
                        is NovelPage.Comments -> NovelCommentsScreen(state, vm, page.workId, onBack)
                        NovelPage.Statistics -> NovelStatisticsScreen(state, vm, onBack)
                        NovelPage.OwnerWorks -> NovelOwnerWorksScreen(state, vm, onBack, onCreate)
                    }
                }
            }
        }
        if (root) Box(Modifier.align(Alignment.BottomCenter).testTag("novel-navigation")
            .onSizeChanged { navigationHeight = it.height }.padding(bottom = inset)) {
            NovelBottomNavigation(roots.indexOf(state.page), liquid, backdrop) { vm.navigate(roots[it]) }
        }
        val notice = state.actionError ?: state.notice
        if (notice != null) Surface(color = if (state.actionError != null) NovelTheme.colors.surface else NovelTheme.colors.primaryContainer,
            shape = CircleShape, modifier = Modifier.align(Alignment.TopCenter).padding(16.dp)) {
            Row(Modifier.padding(start = 18.dp, end = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(novelMessage(notice), color = if (state.actionError != null) NovelTheme.colors.error else NovelTheme.colors.text, fontSize = 12.sp, modifier = Modifier.weight(1f, fill = false).padding(vertical = 12.dp))
                NovelIconButton(NovelIcons.X, stringResource(R.string.novel_en_dismiss_notice), vm::dismissNotice)
            }
        }
    }
}

/** A sibling of the navigation: native ImageViews and Compose text are captured, never the glass. */
@Composable internal fun NovelCapturedPage(backdrop: ViewBitmapBackdrop, enabled: Boolean, captureHeight: Int,
    modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val parent = rememberCompositionContext()
    val latestContent by rememberUpdatedState(content)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var captureView by remember { mutableStateOf<BackdropCaptureFrameLayout?>(null) }
    AndroidView(modifier = modifier, factory = { context ->
        BackdropCaptureFrameLayout(context).apply {
            addView(ComposeView(context).apply {
                consumeWindowInsets = false // Insets have already been applied by the outer Compose host.
                setParentCompositionContext(parent)
                setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
                setContent {
                    // Capture draws only this host's children, not the outer page background.
                    // Keep the theme fill inside the ComposeView so list gaps stay opaque too.
                    Box(Modifier.fillMaxSize().background(NovelTheme.colors.background)) { latestContent() }
                }
            }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            captureView = this
        }
    })
    DisposableEffect(captureView, lifecycle, backdrop, enabled, captureHeight) {
        val binding = captureView?.let { NovelBackdropCaptureBinding(it, backdrop, lifecycle) }
        binding?.update(enabled, captureHeight)
        onDispose { binding?.dispose() }
    }
}

/** Window-relative strip coordinates stay valid across resize, pause/resume and view reattachment. */
internal class NovelBackdropCaptureBinding(
    private val view: BackdropCaptureFrameLayout,
    private val backdrop: ViewBitmapBackdrop,
    private val lifecycle: Lifecycle,
) {
    private var enabled = false
    private var height = 0
    private var listening = false
    private var disposed = false
    private val location = IntArray(2)
    private val layoutListener = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> refresh() }
    private val attachListener = object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) = refresh()
        override fun onViewDetachedFromWindow(v: View) = stop()
    }
    private val lifecycleObserver = LifecycleEventObserver { _, _ -> refresh() }
    private val captureListener = BackdropCaptureFrameLayout.CaptureListener { _, bottom ->
        if (listening && canCapture()) {
            updateOrigin(bottom?.height ?: height.coerceAtMost(view.height))
            backdrop.update(bottom)
        }
    }
    init {
        view.addOnLayoutChangeListener(layoutListener)
        view.addOnAttachStateChangeListener(attachListener)
        lifecycle.addObserver(lifecycleObserver)
    }
    fun update(enabled: Boolean, height: Int) {
        this.enabled = enabled
        this.height = height.coerceAtLeast(0)
        refresh()
    }
    private fun canCapture() = !disposed && enabled && height > 0 && view.isAttachedToWindow &&
        view.isHardwareAccelerated && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) && LiquidGlassCompatibility.isSupported()
    private fun refresh() {
        if (!canCapture()) { stop(); return }
        view.setCaptureHeights(0, height)
        updateOrigin(height.coerceAtMost(view.height))
        if (!listening) {
            listening = true
            view.setCaptureListener(captureListener)
        }
    }
    private fun updateOrigin(stripHeight: Int) {
        view.getLocationInWindow(location)
        backdrop.updateOriginInWindow(Offset(location[0].toFloat(), (location[1] + view.height - stripHeight).toFloat()))
    }
    private fun stop() {
        listening = false
        view.setCaptureListener(null)
        view.setCaptureHeights(0, 0)
        backdrop.update(null)
    }
    fun dispose() {
        if (disposed) return
        disposed = true
        lifecycle.removeObserver(lifecycleObserver)
        view.removeOnLayoutChangeListener(layoutListener)
        view.removeOnAttachStateChangeListener(attachListener)
        stop()
    }
}

@Composable internal fun NovelBottomNavigation(selected: Int, liquid: Boolean, backdrop: top.yukonga.miuix.kmp.blur.Backdrop, onSelect: (Int) -> Unit) {
    val items = listOf(NavigationItem(stringResource(R.string.novel_en_store), NovelIcons.Compass), NavigationItem(stringResource(R.string.novel_en_shelf), NovelIcons.Library), NavigationItem(stringResource(R.string.novel_en_create), NovelIcons.PenLine))
    val c = NovelTheme.colors
    if (liquid) {
        val dark = c.background.luminance() < .5f
        val controller = remember(c, dark) {
            ThemeController(colorSchemeMode = if (dark) ColorSchemeMode.Dark else ColorSchemeMode.Light,
                lightColors = lightColorScheme(primary = c.primary, onPrimary = c.onPrimary, surfaceContainer = c.surface, onSurface = c.text),
                darkColors = darkColorScheme(primary = c.primary, onPrimary = c.onPrimary, surfaceContainer = c.surface, onSurface = c.text))
        }
        CompositionLocalProvider(LocalColorMode provides if (dark) 2 else 1) {
            MiuixTheme(controller = controller) { IosLiquidGlassNavigationBar(items, selected, onSelect, backdrop, isRuntimeShaderSupported(), bottomPaddingOverride = 12.dp) }
        }
    } else {
        Box(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), contentAlignment = Alignment.Center) {
            Surface(color = c.surface, shape = CircleShape, shadowElevation = 3.dp,
                modifier = Modifier.widthIn(max = 320.dp).fillMaxWidth().testTag("novel-navigation-pill")) {
                Row(Modifier.selectableGroup().padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    items.forEachIndexed { index, item ->
                        Column(Modifier.weight(1f).background(if (selected == index) c.primaryContainer else c.surface, CircleShape)
                            .selectable(selected == index, role = Role.Tab, onClick = { onSelect(index) })
                            .heightIn(min = 48.dp).padding(vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically)) {
                            Icon(item.icon, null, Modifier.size(20.dp), tint = if (selected == index) c.primary else c.textSecondary)
                            // AnnotatedString retains the canonical measured MultiParagraph for semantics,
                            // avoiding the simple-string path rebuilding it with different width constraints.
                            Text(AnnotatedString(item.label), color = if (selected == index) c.primary else c.textSecondary, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}
