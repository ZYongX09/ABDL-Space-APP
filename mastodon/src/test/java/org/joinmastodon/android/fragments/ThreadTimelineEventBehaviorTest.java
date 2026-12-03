package org.joinmastodon.android.fragments;

import static org.junit.Assert.*;

import android.app.Fragment;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Rect;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.joinmastodon.android.CompatibilityTestApplication;
import org.joinmastodon.android.E;
import org.joinmastodon.android.GlobalUserPreferences;
import org.joinmastodon.android.MastodonApp;
import org.joinmastodon.android.R;
import org.joinmastodon.android.api.MastodonAPIRequest;
import org.joinmastodon.android.api.requests.accounts.GetAccountStatuses;
import org.joinmastodon.android.api.requests.statuses.GetStatusContext;
import org.joinmastodon.android.api.session.AccountSession;
import org.joinmastodon.android.api.session.AccountSessionManager;
import org.joinmastodon.android.api.session.NBWForumOptionsRepository;
import org.joinmastodon.android.api.NBWV2RepositoryTest;
import org.joinmastodon.android.model.NBWCapabilities;
import org.joinmastodon.android.model.NBWForumOptions;
import org.joinmastodon.android.model.NBWSelection;
import org.joinmastodon.android.events.StatusCountersUpdatedEvent;
import org.joinmastodon.android.events.StatusCreatedEvent;
import org.joinmastodon.android.events.StatusDeletedEvent;
import org.joinmastodon.android.model.Account;
import org.joinmastodon.android.model.Filter;
import org.joinmastodon.android.model.FilterAction;
import org.joinmastodon.android.model.FilterContext;
import org.joinmastodon.android.model.FilterResult;
import org.joinmastodon.android.model.Instance;
import org.joinmastodon.android.model.InstanceV1;
import org.joinmastodon.android.model.Quote;
import org.joinmastodon.android.model.Status;
import org.joinmastodon.android.model.StatusContext;
import org.joinmastodon.android.model.StatusModeration;
import org.joinmastodon.android.ui.displayitems.FooterStatusDisplayItem;
import org.joinmastodon.android.ui.displayitems.ModerationNoticeStatusDisplayItem;
import org.joinmastodon.android.ui.displayitems.StatusDisplayItem;
import org.joinmastodon.android.ui.utils.UiUtils;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.parceler.Parcels;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.annotation.LooperMode;
import org.robolectric.annotation.RealObject;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.shadows.ShadowActivity;
import org.robolectric.shadows.ShadowChoreographer;
import org.robolectric.shadows.ShadowLooper;
import org.robolectric.shadows.ShadowToast;

import java.lang.reflect.Field;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import me.grishka.appkit.FragmentStackActivity;
import me.grishka.appkit.Nav;
import me.grishka.appkit.api.APIRequest;
import me.grishka.appkit.api.Callback;
import me.grishka.appkit.utils.V;

/** Real event listeners and Thread lifecycle/rendering. Only transport/navigation are captured. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk=28, application=CompatibilityTestApplication.class, qualifiers="en",
		shadows={ThreadTimelineEventBehaviorTest.LocalRequests.class, ThreadTimelineEventBehaviorTest.LocalNavigation.class})
@LooperMode(LooperMode.Mode.PAUSED)
public class ThreadTimelineEventBehaviorTest{
	@Implements(MastodonAPIRequest.class) public static class LocalRequests{
		@RealObject MastodonAPIRequest<?> request;
		static final List<MastodonAPIRequest<?>> sent=new ArrayList<>();
		@Implementation public MastodonAPIRequest<?> exec(String account){ sent.add(request); return request; }
	}
	@Implements(Nav.class) public static class LocalNavigation{
		static final List<Fragment> finished=new ArrayList<>();
		@Implementation public static void finish(Fragment fragment){ finished.add(fragment); }
	}

	// Retain production Home/Account event handling and storage; omit only unrelated timeline UI/IO.
	public static class HomeProbe extends HomeTimelineFragment{
		@Override protected void prependItems(List<Status> statuses, boolean notify){ data.addAll(0, statuses); }
		void preload(Status status){ preloadedData.add(status); }
		List<String> ids(){ return data.stream().map(s->s.id).collect(Collectors.toList()); }
	}
	public static class AccountProbe extends AccountTimelineFragment{
		@Override protected void prependItems(List<Status> statuses, boolean notify){ data.addAll(0, statuses); }
		void preload(Status status){ preloadedData.add(status); }
		List<String> ids(){ return data.stream().map(s->s.id).collect(Collectors.toList()); }
	}

	/** Real repository validation/state transitions, with only metadata transport held offline. */
	private static class ReadOnlyMetadata implements NBWForumOptionsRepository.Transport{
		NBWForumOptionsRepository.Result<NBWCapabilities> capabilities;
		NBWForumOptionsRepository.Result<NBWForumOptions> options;
		@Override public NBWForumOptionsRepository.Cancelable capabilities(NBWForumOptionsRepository.Result<NBWCapabilities> result){
			capabilities=result; return ()->{};
		}
		@Override public NBWForumOptionsRepository.Cancelable options(NBWForumOptionsRepository.Result<NBWForumOptions> result){
			options=result; return ()->{};
		}
		@Override public NBWForumOptionsRepository.Cancelable consent(boolean accepted, NBWForumOptionsRepository.Result<Object> result){
			throw new AssertionError("Read-only Thread fixture must never request consent");
		}
	}

	private AccountSession session, previousSession;
	private NBWForumOptionsRepository readOnlyRepository;
	private Instance previousInstance;
	private Map<String, AccountSession> sessions;
	private Map<String, Instance> instances;
	private ActivityController<FragmentStackActivity> lifecycle;
	private ThreadFragment thread;
	private final List<Object> extraListeners=new ArrayList<>();
	private boolean previousShowCounts;

	private org.joinmastodon.android.api.NBWEndpointFixtures endpoints;
	@Before @SuppressWarnings("unchecked") public void setup() throws Exception{
		endpoints=new org.joinmastodon.android.api.NBWEndpointFixtures();
		ShadowChoreographer.setPaused(true);
		MastodonApp.context=RuntimeEnvironment.getApplication(); V.setApplicationContext(MastodonApp.context);
		org.joinmastodon.android.ui.utils.UiUtils.updateLocalizedDateFormatters(MastodonApp.context);
		var ctor=AccountSession.class.getDeclaredConstructor(); ctor.setAccessible(true); session=ctor.newInstance();
		session.domain="thread-ui.offline.example.test";
		session.self=new Account(); session.self.id="42";
		session.self.username=session.self.acct="offline"; session.self.displayName="Offline"; session.self.emojis=List.of();
		session.self.avatar=session.self.avatarStatic="android.resource://"+MastodonApp.context.getPackageName()+"/"+R.drawable.ic_nbw;
		AccountSessionManager manager=AccountSessionManager.getInstance();
		sessions=(Map<String, AccountSession>)field(AccountSessionManager.class, "sessions").get(manager);
		instances=(Map<String, Instance>)field(AccountSessionManager.class, "instances").get(manager);
		previousSession=sessions.put(session.getID(), session);
		InstanceV1 instance=new InstanceV1(); instance.uri=instance.normalizedUri=session.domain; instance.version="4.3.0";
		previousInstance=instances.put(session.domain, instance);
		session.getLocalPreferences().serverSideFiltersSupported=false;
		previousShowCounts=GlobalUserPreferences.showInteractionCounts; GlobalUserPreferences.showInteractionCounts=true;
		LocalRequests.sent.clear(); LocalNavigation.finished.clear();
	}
	@After public void cleanup() throws Exception{
		for(Object listener:extraListeners) E.unregister(listener);
		if(lifecycle!=null) lifecycle.close();
		if(readOnlyRepository!=null) readOnlyRepository.deactivate();
		if(previousSession==null) sessions.remove(session.getID()); else sessions.put(session.getID(), previousSession);
		if(previousInstance==null) instances.remove(session.domain); else instances.put(session.domain, previousInstance);
		GlobalUserPreferences.showInteractionCounts=previousShowCounts;
		LocalRequests.sent.clear(); LocalNavigation.finished.clear(); ShadowChoreographer.setPaused(false); endpoints.close();
	}

	@Test public void homeEventListenerRejectsEveryReplyAndDuplicateIncludingPreloadedIds(){
		HomeProbe home=new HomeProbe(); home.accountID=session.getID(); register(home.eventListener);
		for(String parent:List.of("p_1", "c_2", "nbw_123", "nbw_123_456")){
			Status reply=status("c_"+parent, parent); reply.inReplyToAccountId=session.self.id;
			created(reply); reply.inReplyToAccountId=null; created(reply);
		}
		assertTrue(home.ids().isEmpty());
		created(status("p_new", null)); created(status("p_new", null));
		home.preload(status("p_preloaded", null)); created(status("p_preloaded", null));
		E.post(new StatusCreatedEvent(status("p_other_account", null), "another-account")); idle();
		assertEquals(List.of("p_new"), home.ids());
	}

	@Test public void accountRootEventsRejectSelfRepliesAndMissingParentAccountsAndDuplicates() throws Exception{
		AccountProbe account=accountProbe(GetAccountStatuses.Filter.DEFAULT);
		for(String parent:List.of("p_1", "c_2", "nbw_123", "nbw_123_456")){
			Status reply=status("c_"+parent, parent); reply.inReplyToAccountId=session.self.id;
			created(reply); reply.inReplyToAccountId=null; created(reply);
		}
		assertTrue(account.ids().isEmpty());
		created(status("p_new", null)); created(status("p_new", null));
		account.preload(status("p_preloaded", null)); created(status("p_preloaded", null));
		assertEquals(List.of("p_new"), account.ids());
	}

	@Test public void accountRepliesTabStillAcceptsAReplyExactlyOnce() throws Exception{
		AccountProbe account=accountProbe(GetAccountStatuses.Filter.INCLUDE_REPLIES);
		created(status("c_new", "nbw_123_456")); created(status("c_new", "nbw_123_456"));
		assertEquals(List.of("c_new"), account.ids());
	}

	@Test public void eventBeforeHttpDeduplicatesContextWithoutLosingExistingReplies() throws Exception{
		launchThread(); GetStatusContext request=requestContext(false);
		created(status("c_local", "p_root"));
		success(request, context(List.of(status("p_root", null)), List.of(status("c_local", "p_root"),
				status("c_local", "p_root"), status("c_remote", "p_root"), status("p_root", null))));
		assertEquals(List.of("p_root", "c_local", "c_remote"), threadIDs());
		assertUniqueDisplayRows();
	}

	@Test public void httpBeforeEventDoesNotDuplicateButStillAcceptsNewReplies() throws Exception{
		launchThread();
		success(requestContext(false), context(List.of(), List.of(status("c_remote", "p_root"))));
		created(status("c_remote", "p_root")); created(status("c_local", "c_remote")); created(status("c_local", "c_remote"));
		assertEquals(List.of("p_root", "c_remote", "c_local"), threadIDs()); assertUniqueDisplayRows();
	}

	@Test public void staleRefreshRetainsPendingReplyUntilAcknowledgedAndDeletionDoesNotResurrectIt() throws Exception{
		launchThread(); success(requestContext(false), context(List.of(), List.of(status("c_existing", "p_root"))));
		GetStatusContext refresh=requestContext(true);
		created(status("c_pending", "c_existing"));
		success(refresh, context(List.of(), List.of(status("c_existing", "p_root"), status("c_existing", "p_root"))));
		assertEquals(List.of("p_root", "c_existing", "c_pending"), threadIDs()); assertUniqueDisplayRows();
		E.post(new StatusDeletedEvent("c_pending", session.getID())); idle();
		success(requestContext(true), context(List.of(), List.of(status("c_existing", "p_root"))));
		assertEquals(List.of("p_root", "c_existing"), threadIDs());
	}

	@Test public void deletingMainThroughEventClosesThreadCancelsHttpAndRejectsLateRefreshOrReply() throws Exception{
		launchThread(); GetStatusContext pending=requestContext(false);
		E.post(new StatusDeletedEvent("p_root", "another-account")); idle(); assertTrue(LocalNavigation.finished.isEmpty());
		E.post(new StatusDeletedEvent("p_root", session.getID())); idle();
		assertEquals(List.of(thread), LocalNavigation.finished);
		assertTrue(field(MastodonAPIRequest.class, "canceled").getBoolean(pending));
		assertEquals(View.GONE, thread.getView().findViewById(R.id.reply_button_wrapper).getVisibility());
		int requests=LocalRequests.sent.size(); thread.doLoadData(0, 20); assertEquals(requests, LocalRequests.sent.size());
		// Deliver the genuine callback even after cancellation to exercise the late-response guard.
		success(pending, context(List.of(), List.of(status("c_late", "p_root")))); created(status("c_event_late", "p_root"));
		assertTrue(threadIDs().isEmpty());
	}

	@Test public void mainPostDetailRendersFourInlineActionsAndSharesContentWithoutHidingHistory() throws Exception{
		Status wrapper=status("p_boost_root", null), content=status("p_content", null);
		wrapper.reblog=content;
		content.reblogsCount=17;
		launchThread(wrapper);

		RecyclerView list=(RecyclerView)field(thread.getClass(), "list").get(thread);
		int position=-1;
		for(int i=0;i<thread.displayItems.size();i++){
			if(thread.displayItems.get(i) instanceof FooterStatusDisplayItem footer && wrapper.id.equals(footer.parentID)){
				assertEquals(-1, position);
				assertTrue(footer.fullWidth && footer.hideCounts);
				assertEquals(content.id, footer.status.id);
				position=i+thread.getMainAdapterOffset();
			}
		}
		assertTrue(position>=0);
		((LinearLayoutManager)list.getLayoutManager()).scrollToPositionWithOffset(position-1, 0);
		lifecycle.get().getWindow().getDecorView().requestLayout(); idle();
		RecyclerView.ViewHolder holder=list.findViewHolderForAdapterPosition(position);
		assertTrue(holder instanceof FooterStatusDisplayItem.Holder);
		ViewGroup row=(ViewGroup)holder.itemView;
		assertVisibleInList(list, row);
		List<Integer> actions=new ArrayList<>();
		for(int i=0;i<row.getChildCount();i++){
			View view=row.getChildAt(i);
			if(view.getVisibility()==View.VISIBLE && view.isClickable()) actions.add(view.getId());
		}
		assertEquals(List.of(R.id.favorite_btn, R.id.reply_btn, R.id.bookmark_btn, R.id.share_btn), actions);
		for(int id:new int[]{R.id.favorite, R.id.reply, R.id.bookmark})
			assertEquals("", ((TextView)row.findViewById(id)).getText().toString());

		RecyclerView.ViewHolder metadata=list.findViewHolderForAdapterPosition(position-1);
		assertNotNull(metadata);
		TextView reblogs=metadata.itemView.findViewById(R.id.reblogs);
		assertNotNull(reblogs);
		assertEquals(thread.getResources().getQuantityString(R.plurals.x_reblogs, 17, 17L), reblogs.getText().toString());
		assertTrue(reblogs.isClickable());
		int requests=LocalRequests.sent.size();
		View share=row.findViewById(R.id.share_btn);
		assertVisibleInList(list, share);
		assertEquals(thread.getString(R.string.button_share), share.getContentDescription());
		assertTrue(share.isEnabled() && share.performClick());
		Intent chooser=Shadow.<ShadowActivity>extract(lifecycle.get()).getNextStartedActivity();
		assertNotNull(chooser);
		assertEquals(Intent.ACTION_CHOOSER, chooser.getAction());
		Intent send=chooser.getParcelableExtra(Intent.EXTRA_INTENT);
		assertNotNull(send);
		assertEquals(content.url, send.getStringExtra(Intent.EXTRA_TEXT));
		assertEquals(requests, LocalRequests.sent.size());
	}

	@Test @GraphicsMode(GraphicsMode.Mode.NATIVE) @Config(qualifiers="en-rUS-w393dp-h852dp-mdpi")
	public void blockedPostKeepsNoticeWithoutOuterFrame() throws Exception{
		String notice=StatusModeration.noticeFor("含违规内容");
		Status root=status("p_root", null);
		root.content=notice; // Server-stored notice on the detail route, even without a moderation DTO.
		launchThread(root);
		RecyclerView list=(RecyclerView)field(thread.getClass(), "list").get(thread);
		list.setItemAnimator(null);
		Status reply=status("c_quote", root.id);
		reply.quote=new Quote();
		reply.quote.state=Quote.State.ACCEPTED;
		reply.quote.quotedStatus=status("p_quoted", null);
		success(requestContext(false), context(List.of(), List.of(reply)));
		lifecycle.get().getWindow().getDecorView().requestLayout(); idle();

		View blockedRow=null, blockedFooter=null, quoteBody=null;
		for(int i=0;i<list.getChildCount();i++){
			View child=list.getChildAt(i);
			if(!(list.getChildViewHolder(child) instanceof StatusDisplayItem.Holder<?> holder)
					|| !(holder.getItem() instanceof StatusDisplayItem item)) continue;
			if(root.id.equals(item.parentID)){
				if(item instanceof ModerationNoticeStatusDisplayItem) blockedRow=child;
				if(item instanceof FooterStatusDisplayItem) blockedFooter=child;
			}
			if(reply.id.equals(item.parentID) && item.isQuote && item.getType()==StatusDisplayItem.Type.TEXT) quoteBody=child;
		}
		assertNotNull(blockedRow);
		assertNotNull(blockedFooter);
		assertNotNull(quoteBody);
		TextView label=blockedRow.findViewById(R.id.moderation_notice_text);
		assertNotNull(label);
		assertVisibleInList(list, label);
		assertEquals(notice, label.getText().toString());
		assertEquals(UiUtils.getThemeColor(label.getContext(), R.attr.colorModerationNoticeText), label.getCurrentTextColor());
		assertTrue(thread.displayItems.stream().noneMatch(item->root.id.equals(item.parentID) && item.getType()==StatusDisplayItem.Type.TEXT));

		// RecyclerView.onDraw draws the real list decorations without drawing the child views.
		Bitmap decorations=Bitmap.createBitmap(list.getWidth(), list.getHeight(), Bitmap.Config.ARGB_8888);
		try{
			list.onDraw(new Canvas(decorations));
			int blockedY=Math.round(blockedRow.getY())+blockedRow.getHeight()/2;
			for(int x=0;x<decorations.getWidth();x++)
				assertEquals("No frame around the blocked post", Color.TRANSPARENT, decorations.getPixel(x, blockedY));
			Rect footerBounds=new Rect();
			list.getDecoratedBoundsWithMargins(blockedFooter, footerBounds);
			assertNotEquals("The inter-post divider is still drawn", Color.TRANSPARENT,
					decorations.getPixel(decorations.getWidth()/2, footerBounds.bottom-1));
			assertNotEquals("The regular quote border is still drawn", Color.TRANSPARENT,
					decorations.getPixel(V.dp(48+16), Math.round(quoteBody.getY())+quoteBody.getHeight()/2));
		}finally{
			decorations.recycle();
		}
	}

	@Test public void realListEventListenerUpdatesVisibleAndPreloadedContentNotReblogShells() throws Exception{
		launchThread();
		Status visible=status("boost_visible", null); visible.favouritesCount=91; visible.bookmarksCount=92;
		visible.reblog=status("nbw_123", "p_root");
		success(requestContext(false), context(List.of(), List.of(visible)));
		Status preloaded=status("boost_preloaded", null); preloaded.favouritesCount=81; preloaded.bookmarksCount=82;
		preloaded.reblog=status("nbw_123", "p_root"); statuses(thread, "preloadedData").add(preloaded);
		RecyclerView list=(RecyclerView)field(thread.getClass(), "list").get(thread);
		int footerPosition=-1;
		for(int position=0;position<thread.displayItems.size();position++){
			if(thread.displayItems.get(position) instanceof FooterStatusDisplayItem footer && footer.status==visible.reblog){
				assertEquals("There must be exactly one target content footer", -1, footerPosition);
				footerPosition=position;
			}
		}
		assertTrue("The genuine target footer must exist in the production adapter", footerPosition>=0);
		assertTrue(list.getLayoutManager() instanceof LinearLayoutManager);
		((LinearLayoutManager)list.getLayoutManager()).scrollToPositionWithOffset(footerPosition, 0);
		lifecycle.get().getWindow().getDecorView().requestLayout(); idle();
		RecyclerView.ViewHolder target=list.findViewHolderForAdapterPosition(footerPosition);
		assertTrue("The target footer must be bound before the counter event", target instanceof FooterStatusDisplayItem.Holder);
		assertSame(visible.reblog, ((FooterStatusDisplayItem.Holder)target).getItem().status);
		assertVisibleInList(list, target.itemView);
		assertFalse(target.itemView.findViewById(R.id.favorite_btn).isSelected());
		assertFalse(target.itemView.findViewById(R.id.bookmark_btn).isSelected());
		Status authoritative=status("nbw_123", null); authoritative.favouritesCount=42; authoritative.favourited=true;
		authoritative.bookmarksCount=12; authoritative.bookmarked=true;
		E.post(new StatusCountersUpdatedEvent(authoritative, StatusCountersUpdatedEvent.CounterType.FAVORITES));
		E.post(new StatusCountersUpdatedEvent(authoritative, StatusCountersUpdatedEvent.CounterType.BOOKMARKS)); idle();
		for(Status content:List.of(visible.reblog, preloaded.reblog)){
			assertEquals(42, content.favouritesCount); assertTrue(content.favourited);
			assertEquals(12, content.bookmarksCount); assertTrue(content.bookmarked);
		}
		assertEquals(91, visible.favouritesCount); assertEquals(92, visible.bookmarksCount);
		assertEquals(81, preloaded.favouritesCount); assertEquals(82, preloaded.bookmarksCount);
		boolean rebound=false;
		for(int i=0;i<list.getChildCount();i++){
			RecyclerView.ViewHolder holder=list.getChildViewHolder(list.getChildAt(i));
			if(holder instanceof FooterStatusDisplayItem.Holder footer && footer.getItem().status==visible.reblog){
				assertSame("The event must rebind the already-visible holder", target, footer);
				assertVisibleInList(list, footer.itemView);
				assertTrue(footer.itemView.findViewById(R.id.favorite_btn).isSelected());
				assertTrue(footer.itemView.findViewById(R.id.bookmark_btn).isSelected()); rebound=true;
			}
		}
		assertTrue("The genuine visible footer must be rebound by EventListener", rebound);
	}

	@Test public void threadContextHonorsModernFilterContextInsteadOfHidingHomeOnlyMatches() throws Exception{
		launchThread(); session.getLocalPreferences().serverSideFiltersSupported=true;
		Status homeHidden=status("c_home", "p_root"); homeHidden.filtered=List.of(hiddenIn(FilterContext.HOME));
		Status threadHidden=status("c_thread", "p_root"); threadHidden.filtered=List.of(hiddenIn(FilterContext.THREAD));
		success(requestContext(false), context(List.of(), List.of(homeHidden, threadHidden)));
		assertEquals(List.of("p_root", "c_home"), threadIDs());
		Status hiddenEvent=status("c_event_hidden", "p_root"); hiddenEvent.filtered=List.of(hiddenIn(FilterContext.THREAD));
		created(hiddenEvent); assertEquals(List.of("p_root", "c_home"), threadIDs());
	}

	@Test @Config(qualifiers="zh-rCN") public void degradedRemoteContextShowsLocalRepliesOnceAndRetryUsesSameRoot() throws Exception{
		launchThread("nbw_123");
		success(requestContext(false), degradedContext(List.of(status("c_local", "nbw_123"))));
		assertEquals(List.of("nbw_123", "c_local"), threadIDs()); assertUniqueDisplayRows();
		ViewGroup container=snackbarContainer(); Object snackbar=container.getTag(R.id.current_snackbar);
		assertNotNull(snackbar);
		assertEquals("外站回复暂不可用，已显示本站评论", thread.getString(R.string.nbw_context_degraded));
		assertEquals(1, viewsWithText(container, thread.getString(R.string.nbw_context_degraded)).size());
		success(requestContext(true), degradedContext(List.of(status("c_local", "nbw_123"))));
		assertSame(snackbar, container.getTag(R.id.current_snackbar));
		int requests=contextRequests().size();
		TextView retry=onlyText(container, thread.getString(R.string.retry)); assertTrue(retry.performClick()); idle();
		assertEquals(requests+1, contextRequests().size());
		GetStatusContext pending=contextRequests().get(requests);
		assertEquals("/statuses/nbw_123/context", field(MastodonAPIRequest.class, "path").get(pending));
		assertTrue(field(thread.getClass(), "refreshing").getBoolean(thread));
		assertTrue(retry.performClick()); idle(); assertEquals(requests+1, contextRequests().size());
		success(pending, degradedContext(List.of(status("c_local", "nbw_123"))));
		assertSame(snackbar, container.getTag(R.id.current_snackbar));
		assertEquals(1, viewsWithText(container, thread.getString(R.string.nbw_context_degraded)).size());
		success(requestContext(true), context(List.of(), List.of(status("c_local", "nbw_123"), status("nbw_123_456", "nbw_123"))));
		assertNull(container.getTag(R.id.current_snackbar));
		assertTrue(viewsWithText(container, thread.getString(R.string.nbw_context_degraded)).isEmpty());
		assertEquals(List.of("nbw_123", "c_local", "nbw_123_456"), threadIDs());
		success(requestContext(true), degradedContext(List.of(status("c_local", "nbw_123"))));
		assertNotNull(container.getTag(R.id.current_snackbar)); assertNotSame(snackbar, container.getTag(R.id.current_snackbar));
	}

	@Test @Config(qualifiers="zh-rCN") public void emptyDegradedContextStillWarnsThatExternalRepliesWereNotRetrieved() throws Exception{
		launchThread("nbw_123"); success(requestContext(false), degradedContext(List.of()));
		assertEquals(List.of("nbw_123"), threadIDs());
		assertEquals("外站回复暂不可用，尚未取回外站回复", thread.getString(R.string.nbw_context_degraded_empty));
		ViewGroup container=snackbarContainer(); assertNotNull(container.getTag(R.id.current_snackbar));
		assertEquals(1, viewsWithText(container, thread.getString(R.string.nbw_context_degraded_empty)).size());
		assertTrue(viewsWithText(container, thread.getString(R.string.nbw_context_degraded)).isEmpty());
		Object snackbar=container.getTag(R.id.current_snackbar);
		success(requestContext(true), degradedContext(List.of())); assertSame(snackbar, container.getTag(R.id.current_snackbar));
	}

	@Test public void degradedNoticeIsRemovedOnExitAndDoesNotReappearFromLateResponses() throws Exception{
		launchThread("nbw_123"); success(requestContext(false), degradedContext(List.of(status("c_local", "nbw_123"))));
		ViewGroup container=snackbarContainer(); assertNotNull(container.getTag(R.id.current_snackbar));
		GetStatusContext late=requestContext(true); thread.onHidden();
		assertNull(container.getTag(R.id.current_snackbar));
		assertTrue(viewsWithText(container, thread.getString(R.string.nbw_context_degraded)).isEmpty());
		success(late, degradedContext(List.of(status("c_local", "nbw_123")))); assertNull(container.getTag(R.id.current_snackbar));
		thread.onShown(); assertNull(container.getTag(R.id.current_snackbar));
		success(requestContext(true), context(List.of(), List.of()));
		success(requestContext(true), degradedContext(List.of())); assertNotNull(container.getTag(R.id.current_snackbar));
		lifecycle.pause(); assertNull(container.getTag(R.id.current_snackbar));
		lifecycle.resume(); assertNull(container.getTag(R.id.current_snackbar));
		success(requestContext(true), context(List.of(), List.of()));
		success(requestContext(true), degradedContext(List.of())); assertNotNull(container.getTag(R.id.current_snackbar));
		thread.getFragmentManager().beginTransaction().remove(thread).commit();
		thread.getFragmentManager().executePendingTransactions(); idle();
		assertNull(container.getTag(R.id.current_snackbar)); assertNull(thread.getView());
	}

	@Test public void rootDeletionDismissesDegradedNoticeAndRejectsLateRetryAndSuccess() throws Exception{
		launchThread("nbw_123"); success(requestContext(false), degradedContext(List.of(status("c_local", "nbw_123"))));
		ViewGroup container=snackbarContainer(); TextView retry=onlyText(container, thread.getString(R.string.retry));
		GetStatusContext pending=requestContext(true);
		E.post(new StatusDeletedEvent("nbw_123", session.getID())); idle();
		assertEquals(List.of(thread), LocalNavigation.finished); assertNull(container.getTag(R.id.current_snackbar));
		assertTrue(field(MastodonAPIRequest.class, "canceled").getBoolean(pending));
		int requests=contextRequests().size(); assertTrue(retry.performClick()); idle();
		thread.doLoadData(0, 20); assertEquals(requests, contextRequests().size());
		success(pending, degradedContext(List.of(status("c_late", "nbw_123"))));
		assertNull(container.getTag(R.id.current_snackbar)); assertFalse(threadIDs().contains("c_late"));
	}

	@Test public void nativeDegradedContextIsSilentWithEmptyLocalAndPendingReplies() throws Exception{
		assertNativeDegradationStaysSilent(status("p_root", null));
	}

	@Test public void crossPostedNativeContextWithBoundNbwAuthorIsStillSilent() throws Exception{
		session.self.nbwUsername="bound_external_name";
		Status root=status("p_root", null); root.nbwTid=123L; root.nbwFid=27;
		root.nbwSync=new Status.NBWSync(); root.nbwSync.state="synced";
		assertNativeDegradationStaysSilent(root);
	}

	@Test public void legacyNumericNativeContextIsSilentAndRendersLocalReplies() throws Exception{
		session.self.nbwUsername="bound_external_name";
		assertNativeDegradationStaysSilent(status("123", null));
	}

	@Test public void nativeCommentContextIsSilentAndRendersLocalReplies() throws Exception{
		assertNativeDegradationStaysSilent(status("c_root", "p_parent"));
	}

	@Test public void nativeDegradationImmediatelyDismissesExistingNoticeAndRejectsItsStaleRetry() throws Exception{
		launchThread("nbw_123"); success(requestContext(false), degradedContext(List.of()));
		ViewGroup container=snackbarContainer(); assertNotNull(container.getTag(R.id.current_snackbar));
		TextView staleRetry=onlyText(container, thread.getString(R.string.retry));
		// Retain a genuine old notice/action while the authoritative thread is native.
		field(ThreadFragment.class, "mainStatus").set(thread, status("p_root", null));
		ShadowToast.reset();
		success(requestContext(true), degradedContext(List.of(status("c_local", "p_root"))));
		assertEquals(List.of("p_root", "c_local"), threadIDs()); assertUniqueDisplayRows();
		assertNoNbwContextNotice(); assertNull(field(ThreadFragment.class, "nbwContextSnackbar").get(thread));
		assertTrue(field(ThreadFragment.class, "nbwContextUnavailable").getBoolean(thread));
		int requests=contextRequests().size(); assertTrue(staleRetry.performClick()); idle();
		assertEquals(requests, contextRequests().size()); assertNoNbwContextNotice();
	}

	@Test public void degradedNbwFloorContextStillOffersOneRetryNotice() throws Exception{
		launchThread("nbw_123_456"); success(requestContext(false), degradedContext(List.of()));
		ViewGroup container=snackbarContainer(); Object notice=container.getTag(R.id.current_snackbar); assertNotNull(notice);
		int requests=contextRequests().size();
		assertTrue(onlyText(container, thread.getString(R.string.retry)).performClick()); idle();
		assertEquals(requests+1, contextRequests().size());
		GetStatusContext retry=contextRequests().get(requests);
		assertEquals("/statuses/nbw_123_456/context", field(MastodonAPIRequest.class, "path").get(retry));
		success(retry, degradedContext(List.of()));
		assertSame(notice, container.getTag(R.id.current_snackbar));
		assertEquals(1, viewsWithText(container, thread.getString(R.string.nbw_context_degraded_empty)).size());
	}

	private void assertNativeDegradationStaysSilent(Status root) throws Exception{
		launchThread(root); ShadowToast.reset();
		StatusContext empty=degradedContext(List.of()); success(requestContext(false), empty);
		assertTrue(empty.nbwUnavailable); assertEquals(List.of(root.id), threadIDs()); assertNoNbwContextNotice();
		Status local=status("c_local", root.id), legacy=status("72", "c_local");
		StatusContext degraded=degradedContext(List.of(local, legacy)); success(requestContext(true), degraded);
		assertTrue(degraded.nbwUnavailable); assertEquals(List.of(root.id, "c_local", "72"), threadIDs());
		created(status("c_pending", "c_local"));
		success(requestContext(true), degradedContext(List.of(local, legacy)));
		assertEquals(List.of(root.id, "c_local", "72", "c_pending"), threadIDs()); assertUniqueDisplayRows();
		for(String id:threadIDs()) assertTrue("Display items must include "+id, thread.displayItems.stream().anyMatch(item->id.equals(item.parentID)));
		assertTrue(field(ThreadFragment.class, "nbwContextUnavailable").getBoolean(thread));
		assertFalse(field(ThreadFragment.class, "nbwContextNoticeShown").getBoolean(thread));
		assertNoNbwContextNotice();
		int requests=contextRequests().size();
		thread.onHidden(); thread.onShown(); lifecycle.pause().resume(); idle();
		assertEquals(requests, contextRequests().size()); assertNoNbwContextNotice();
		success(requestContext(true), context(List.of(), List.of(local, legacy, status("c_pending", "c_local"))));
		assertFalse(field(ThreadFragment.class, "nbwContextUnavailable").getBoolean(thread));
		assertEquals(List.of(root.id, "c_local", "72", "c_pending"), threadIDs()); assertNoNbwContextNotice();
	}

	private void assertNoNbwContextNotice() throws Exception{
		ViewGroup container=snackbarContainer(); assertNull(container.getTag(R.id.current_snackbar));
		assertTrue(viewsWithText(container, thread.getString(R.string.nbw_context_degraded)).isEmpty());
		assertTrue(viewsWithText(container, thread.getString(R.string.nbw_context_degraded_empty)).isEmpty());
		assertTrue(viewsWithText(container, thread.getString(R.string.retry)).isEmpty());
		assertNull(ShadowToast.getTextOfLatestToast());
	}

	private AccountProbe accountProbe(GetAccountStatuses.Filter filter) throws Exception{
		AccountProbe account=new AccountProbe(); account.accountID=session.getID();
		field(AccountTimelineFragment.class, "user").set(account, session.self);
		field(AccountTimelineFragment.class, "filter").set(account, filter); register(account.eventListener); return account;
	}
	private void grantReadOnlyMetadata(){
		ReadOnlyMetadata metadata=new ReadOnlyMetadata();
		readOnlyRepository=new NBWForumOptionsRepository(metadata, ()->0L, new NBWForumOptionsRepository.SelectionStore(){
			@Override public NBWSelection load(){ return NBWSelection.ai(); }
			@Override public void save(NBWSelection value){}
		}, ()->{}, Runnable::run);
		try{
			field(AccountSession.class, "nbwForumOptionsRepository").set(session, readOnlyRepository);
		}catch(ReflectiveOperationException error){ throw new AssertionError(error); }
		readOnlyRepository.activate();
		metadata.capabilities.success(NBWV2RepositoryTest.capabilities("read_only"));
		metadata.options.success(NBWV2RepositoryTest.options());
		assertEquals(NBWForumOptionsRepository.State.READY, readOnlyRepository.getSnapshot().state);
		assertTrue(readOnlyRepository.getSnapshot().canRead()); assertFalse(readOnlyRepository.getSnapshot().canWrite());
	}

	private void register(Object listener){ E.register(listener); extraListeners.add(listener); }
	private void created(Status status){ E.post(new StatusCreatedEvent(status, session.getID())); idle(); }
	private void launchThread(){ launchThread("p_root"); }
	private void launchThread(String rootID){ launchThread(status(rootID, null)); }
	private void launchThread(Status root){
		if(root.id.startsWith("nbw_")) grantReadOnlyMetadata();
		lifecycle=Robolectric.buildActivity(FragmentStackActivity.class);
		FragmentStackActivity activity=lifecycle.get(); activity.setTheme(R.style.Theme_Mastodon_Light); lifecycle.create();
		thread=new ThreadFragment(); Bundle args=new Bundle(); args.putString("account", session.getID());
		args.putParcelable("status", Parcels.wrap(root)); args.putBoolean("noAutoLoad", true); thread.setArguments(args);
		activity.showFragment(thread); lifecycle.start().resume().visible(); idle(); assertNotNull(thread.getView());
	}
	private GetStatusContext requestContext(boolean refreshing) throws Exception{
		field(thread.getClass(), "refreshing").setBoolean(thread, refreshing);
		thread.doLoadData(0, 20);
		return (GetStatusContext)LocalRequests.sent.stream().filter(GetStatusContext.class::isInstance).reduce((a,b)->b).orElseThrow();
	}
	private Status status(String id, String parent){
		Status status=Status.ofFake(id, "<p>Offline body</p>", Instant.parse("2026-10-22T00:00:00Z"));
		status.account=session.self; status.uri=status.url="https://"+session.domain+"/statuses/"+id;
		status.inReplyToId=parent; status.favouritesCount=7; status.bookmarksCount=3; return status;
	}
	private static StatusContext context(List<Status> ancestors, List<Status> descendants){
		StatusContext context=new StatusContext(); context.ancestors=ancestors; context.descendants=descendants; return context;
	}
	private static StatusContext degradedContext(List<Status> descendants){
		StatusContext context=context(List.of(), descendants); context.nbwUnavailable=true; return context;
	}
	private ViewGroup snackbarContainer() throws Exception{ return (ViewGroup)field(thread.getClass(), "contentWrap").get(thread); }
	private List<GetStatusContext> contextRequests(){
		return LocalRequests.sent.stream().filter(GetStatusContext.class::isInstance).map(GetStatusContext.class::cast).collect(Collectors.toList());
	}
	private static List<TextView> viewsWithText(View view, String text){
		ArrayList<TextView> matches=new ArrayList<>();
		// Ignore hidden error/retry layouts, including visible children of a hidden ancestor.
		// Traverse every shown branch: two visible notices must still count as two, never pick the first.
		if(view==null || view.getVisibility()!=View.VISIBLE || !view.isShown()) return matches;
		if(view instanceof TextView label && text.contentEquals(label.getText())) matches.add(label);
		if(view instanceof ViewGroup group){
			for(int i=0;i<group.getChildCount();i++) matches.addAll(viewsWithText(group.getChildAt(i), text));
		}
		return matches;
	}
	private static TextView onlyText(View view, String text){
		idle();
		List<TextView> matches=viewsWithText(view, text); assertEquals(1, matches.size());
		TextView action=matches.get(0);
		assertTrue("Retry must be an attached, shown action", action.isAttachedToWindow() && action.isShown());
		Rect visible=new Rect();
		assertTrue("Retry must be inside the real window viewport", action.getGlobalVisibleRect(visible) && !visible.isEmpty());
		assertTrue("Retry must be enabled and clickable", action.isEnabled() && action.isClickable());
		return action;
	}
	private static void assertVisibleInList(RecyclerView list, View child){
		assertTrue("The target footer must really be attached", list.isAttachedToWindow() && child.isAttachedToWindow());
		assertTrue("The target footer must be shown", child.isShown());
		Rect viewport=new Rect(), visible=new Rect();
		assertTrue(list.getGlobalVisibleRect(viewport));
		assertTrue(child.getGlobalVisibleRect(visible));
		assertTrue("The target footer must intersect the actual RecyclerView viewport", visible.intersect(viewport) && !visible.isEmpty());
	}
	private static FilterResult hiddenIn(FilterContext context){
		Filter filter=new Filter(); filter.id="hide_"+context; filter.title="Offline filter";
		filter.context=EnumSet.of(context); filter.filterAction=FilterAction.HIDE;
		FilterResult result=new FilterResult(); result.filter=filter; return result;
	}
	private List<String> threadIDs() throws Exception{ return statuses(thread, "data").stream().map(s->s.id).collect(Collectors.toList()); }
	private void assertUniqueDisplayRows(){
		List<String> keys=thread.displayItems.stream().map(s->s.parentID+":"+s.index+":"+s.getType()).collect(Collectors.toList());
		assertEquals(keys.size(), keys.stream().distinct().count());
	}
	@SuppressWarnings("unchecked") private static List<Status> statuses(Object object, String name) throws Exception{ return (List<Status>)field(object.getClass(), name).get(object); }
	@SuppressWarnings("unchecked") private static void success(MastodonAPIRequest<?> request, Object result) throws Exception{
		((Callback<Object>)field(APIRequest.class, "callback").get(request)).onSuccess(result); idle();
	}
	private static Field field(Class<?> type, String name) throws NoSuchFieldException{
		for(Class<?> current=type;current!=null;current=current.getSuperclass()){
			try{ Field field=current.getDeclaredField(name); field.setAccessible(true); return field; }catch(NoSuchFieldException ignored){}
		}
		throw new NoSuchFieldException(name);
	}
	private static void idle(){
		for(int frame=0;frame<3;frame++){
			ShadowLooper.getShadowMainLooper().idleFor(ShadowChoreographer.getFrameDelay());
			ShadowLooper.idleMainLooper();
		}
	}
}
