package org.joinmastodon.android.fragments.discover;

import android.Manifest;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import com.squareup.otto.Subscribe;
import android.provider.Settings;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import me.grishka.appkit.Nav;
import me.grishka.appkit.api.Callback;
import me.grishka.appkit.api.ErrorResponse;
import me.grishka.appkit.fragments.AppKitFragment;

import org.joinmastodon.android.E;
import org.joinmastodon.android.GlobalUserPreferences;
import org.joinmastodon.android.api.session.ContentAccessCoordinator;
import org.joinmastodon.android.events.SponsorChangedEvent;
import org.joinmastodon.android.model.map.FriendMapStore;
import org.joinmastodon.android.R;
import org.joinmastodon.android.api.MastodonAPIRequest;
import org.joinmastodon.android.api.MastodonErrorResponse;
import org.joinmastodon.android.api.requests.map.MapRequest;
import org.joinmastodon.android.api.session.AccountSession;
import org.joinmastodon.android.api.session.AccountSessionManager;
import org.joinmastodon.android.fragments.ProfileFragment;
import org.joinmastodon.android.fragments.settings.BabyVerificationFragment;
import org.joinmastodon.android.fragments.sponsors.SponsorCenterFragment;
import org.joinmastodon.android.model.map.MapModels;
import org.joinmastodon.android.ui.M3AlertDialogBuilder;
import org.joinmastodon.android.ui.compose.navigation.MapNavigationBackdrop;
import org.joinmastodon.android.ui.map.FriendMapOverlay;
import org.joinmastodon.android.ui.map.MapDeviceLocation;
import org.joinmastodon.android.ui.map.MapProvider;
import org.joinmastodon.android.ui.map.MapProviderRegistry;
import org.joinmastodon.android.ui.sheets.SponsorNoticeSheet;
import org.joinmastodon.android.ui.utils.UiUtils;

public class FriendMapFragment extends AppKitFragment implements MapProvider.Listener,FriendMapOverlay.Actions{
	public interface MapBackdropListener{
		void onMapBackdropChanged(@Nullable View source,@Nullable Bitmap snapshot);
	}
	private MapBackdropListener mapBackdropListener;
	private View backdropSource;
	private Bitmap backdropSnapshot;
	/** Registration is independent of activation; Home binds before setTabVisible. */
	public void setMapBackdropListener(@Nullable MapBackdropListener listener){
		mapBackdropListener=listener;
		if(listener!=null){
			listener.onMapBackdropChanged(backdropSource,backdropSnapshot!=null && !backdropSnapshot.isRecycled()?backdropSnapshot:null);
			if(backdropSnapshot==null) scheduleSnapshot();
		}
	}
	private void publishBackdrop(@Nullable View source,@Nullable Bitmap snapshot){
		backdropSource=source; backdropSnapshot=source!=null && snapshot!=null && !snapshot.isRecycled()?snapshot:null;
		if(mapBackdropListener!=null) mapBackdropListener.onMapBackdropChanged(backdropSource,backdropSnapshot);
	}
	@Nullable public MapNavigationBackdrop getMapGlassFrames(){
		return overlay==null ? null : overlay.glassFrames();
	}
	private void publishProviderBackdrop(){
		View source=baseMapAllowed() && provider!=null && provider.isReady()?provider.getSampleSource():null;
		if(backdropSource!=source){
			snapshotGeneration++;
			if(overlay!=null) overlay.setSampleSource(source);
			publishBackdrop(source,null);
		}
	}
	private static final int LOCATION_REQUEST=7041;
	// The privacy summary shows fully only on the first map open of this app process.
	private static boolean firstPrivacyReveal=true;
	private final Handler main=new Handler(Looper.getMainLooper());
	private final Set<String> attemptedProviders=new HashSet<>();
	private final List<MapModels.Point> visiblePoints=new ArrayList<>();
	private List<MapModels.Group> visibleGroups=List.of();
	private FriendMapMembers members;
	private String accountID,preferredProvider="auto";
	private AccountSession session;
	private FriendMapStore store;
	private FriendMapReader reader;
	private ContentAccessCoordinator.Cancelable gateObserver;
	private Runnable removeMapObserver;
	private boolean policyBlocked,firstCameraPending,initialLocation,awaitingPermission;
	private int locationGeneration;
	private boolean allowInitialFix;
	private final Runnable initialCamera=()->{ firstCameraPending=false; queryCurrentViewport(); };
	private final FriendMapReader.Host mapHost=new FriendMapReader.Host(){
		@Override public boolean readable(){ return personalDataAllowed(); }
		@Override public void hidePeople(){ clearPeople(); }
		@Override public void message(int resource){ if(overlay!=null) overlay.setMessage(resource==0?"":getString(resource),false); }
		@Override public void onAccessError(ErrorResponse error){ showError(error); }
		@Override public void display(FriendMapStore.Frame frame,MapProvider.CameraState camera,boolean loading,boolean refreshing,boolean retry){
			if(!personalDataAllowed() || provider==null || overlay==null) return;
			List<MapModels.Point> people=provider.visiblePoints(frame.points(),camera);
			boolean changed=!visiblePoints.equals(people);
			if(changed){
				visiblePoints.clear(); visiblePoints.addAll(people);
				overlay.setPoints(visiblePoints);
			}
			MapProvider.Overview overview;
			if(frame.groups().isEmpty()){
				provider.renderSafe(visiblePoints);
				overview=new MapProvider.Overview(visiblePoints.size(),true);
			}else overview=provider.renderOverview(visiblePoints,frame.groups(),camera);
			if(changed || !visibleGroups.equals(overview.groups())){
				invalidateCameraSnapshot(); overlay.setSnapshot(null); publishBackdrop(backdropSource,null);
			}
			visibleGroups=overview.groups();
			if(members!=null && (!visibleGroups.contains(members.group) || refreshing)) closeOverviewPage();
			overlay.setOverview(overview.people(),overview.exact(),visibleGroups);
			overlay.setReadState(frame.complete() && provider.isProjectionComplete(),loading,refreshing,retry,frame.updated());
			publishProviderBackdrop(); scheduleSnapshot();
		}
	};
	private MapProvider provider;
	private MapModels.Settings settings;
	private MapModels.Access access=MapModels.Access.LOADING;
	private MapModels.Point self;
	private MapProvider.CameraState lastCamera;
	private MapDeviceLocation.Request locationRequest;
	private MastodonAPIRequest<?> settingsRequest,presenceRequest,viewportRequest;
	private FriendMapOverlay overlay;
	private boolean destroyed=true,resumed,tabVisible,active,picking,snapshotBusy,returningFromGate;
	private SponsorNoticeSheet sponsorSheet;
	private AlertDialog stopServiceDialog;
	private boolean publishOnLocation,snapshotPending,cameraMoving;
	private int generation,queryGeneration,snapshotGeneration,snapshotRequest,topInset,bottomInset;
	private Runnable viewportDebounce,snapshotDebounce,snapshotTimeout;
	private Bundle providerState;

	public static FriendMapFragment newInstance(String accountID){
		FriendMapFragment fragment=new FriendMapFragment(); Bundle args=new Bundle(); args.putString("account",accountID); fragment.setArguments(args); return fragment;
	}
	@Override public void onCreate(Bundle state){
		super.onCreate(state); accountID=getArguments().getString("account"); session=AccountSessionManager.getInstance().tryGetAccount(accountID);
		// The bottom-tab label belongs to navigation, not this standalone page's toolbar.
		tabVisible=!getArguments().getBoolean("__is_tab",false); setTitle("");
		if(state!=null) preferredProvider=state.getString("map_provider","auto");
		if(session!=null) store=session.friendMapStore();
	}
	@Override public View onCreateView(LayoutInflater inflater,ViewGroup container,Bundle state){
		destroyed=false; generation++;
		overlay=new FriendMapOverlay(getActivity(),this);
		overlay.setBackStateListener(()->{
			if(getActivity() instanceof org.joinmastodon.android.ui.navigation.StackBackActivity host) host.refreshBackCallbacks();
		});
		overlay.setNavigationInsets(topInset,bottomInset); overlay.showLoadingGate();
		E.register(this);
		if(session!=null){
			removeMapObserver=session.observeMapVisibility(this::onVisibilityInvalidated);
			if(ContentAccessCoordinator.applies(session)) gateObserver=session.getContentAccessCoordinator().observe(snapshot->{
				boolean previous=policyBlocked;
				policyBlocked=snapshot.withholdsContent();
				if(policyBlocked || !session.ownsMapStore(store)) onVisibilityInvalidated();
				else if(previous && active) loadSettings(false);
			});
		}
		updateActivityState(); return overlay;
	}
	public void setNavigationInsets(int top,int bottom){ topInset=Math.max(0,top); bottomInset=Math.max(0,bottom); if(overlay!=null) overlay.setNavigationInsets(topInset,bottomInset); }
	public void setTabVisible(boolean visible){ tabVisible=visible; updateActivityState(); }
	@Override public void onHiddenChanged(boolean hidden){ super.onHiddenChanged(hidden); if(hidden) setTabVisible(false); else if(!getArguments().getBoolean("__is_tab",false)) setTabVisible(true); }
	@Override public void onApplyWindowInsets(WindowInsets insets){
		if(!getArguments().getBoolean("__is_tab",false)) setNavigationInsets(insets.getSystemWindowInsetTop(),insets.getSystemWindowInsetBottom());
	}
	private boolean sessionValid(){
		AccountSessionManager manager=AccountSessionManager.getInstance();
		return session!=null && session.ownsMapStore(store) && manager.tryGetAccount(accountID)==session
				&& accountID.equals(manager.getLastActiveAccountID()) && accountID.equals(session.getID())
				&& session.token!=null && session.token.accessToken!=null && !session.token.accessToken.isBlank();
	}
	@Subscribe public void onSponsorChanged(SponsorChangedEvent event){
		if(accountID.equals(event.accountID) && !destroyed) onVisibilityInvalidated();
	}
	private void onVisibilityInvalidated(){
		if(store!=null) store.clear();
		if(destroyed || overlay==null) return;
		if(!sessionValid() || policyBlocked){
			blockAccess(MapModels.Access.ERROR);
			overlay.showErrorGate(getString(policyBlocked?R.string.content_access_unavailable:R.string.map_ui_login_required));
		}else if(active){
			if(settingsRequest!=null && ("PUT".equals(settingsRequest.getMethod()) || "POST".equals(settingsRequest.getMethod()))){
				clearPeople(); return;
			}
			// Cancel selection and stale reads/writes as a unit. A null reader must not switch an
			// already negotiated account to legacy browsing after a relationship change.
			loadSettings(false);
		}
	}
	private boolean live(int expected){ return !destroyed && active && generation==expected && getActivity()!=null && sessionValid(); }
	private boolean consentAccepted(){ return settings!=null && MapModels.consentAccepted(settings.consent); }
	private boolean personalDataAllowed(){ return active && !destroyed && !policyBlocked && sessionValid() && consentAccepted() && settings.babyVerified && MapModels.allowsPersonalData(access); }
	private boolean baseMapAllowed(){ return active && !destroyed && sessionValid() && consentAccepted() && MapModels.allowsBaseMap(access); }
	private void updateActivityState(){
		boolean next=!destroyed && resumed && tabVisible && overlay!=null && sessionValid();
		if(next==active) return;
		active=next;
		if(active){
			session.setMapPaused(store,false);
			boolean recheck=returningFromGate; returningFromGate=false;
			overlay.enterMapDefaults();
			if(firstPrivacyReveal){ firstPrivacyReveal=false; if(!overlay.privacyExpanded()) overlay.setPrivacyExpanded(true,false); }
			if(policyBlocked){ onVisibilityInvalidated(); return; }
			long time=SystemClock.elapsedRealtime();
			store.expire(time);
			MapModels.Settings cached=recheck?null:store.resume(time);
			if(cached!=null){
				lastCamera=store.camera();
				if(applySettings(cached)){
					if(provider!=null && lastCamera!=null) moveCamera(lastCamera);
					queryCurrentViewport();
				}
			}else loadSettings(!recheck);
		}else{
			boolean retain=reader!=null && !returningFromGate && sessionValid() && !policyBlocked
					&& settingsRequest==null && presenceRequest==null && !picking;
			if(retain){
				store.remember(settings,lastCamera);
				session.setMapPaused(store,true);
			}
			resetView(MapModels.Access.LOADING,!retain);
			if(provider!=null) provider.onPause();
			if(overlay!=null){ overlay.setBusy(false); overlay.setSampleSource(null); overlay.setSnapshot(null); overlay.showLoadingGate(); }
		}
	}
	/** Local cancellation must never delete/hide server presence: offline and logout retain it. */
	private void blockAccess(MapModels.Access next){ resetView(next,true); }
	private void resetView(MapModels.Access next,boolean revoke){
		access=next; generation++; queryGeneration++; cancelAll();
		if(revoke && store!=null) store.clear();
		if(stopServiceDialog!=null){ stopServiceDialog.dismiss(); stopServiceDialog=null; }
		if(picking) cancelPin();
		if(revoke && settings!=null){ settings.point=null; settings.active=false; }
		lastCamera=null; providerState=null;
		clearPeople();
	}
	private void clearPeople(){
		clearSnapshotWork(); publishBackdrop(null,null);
		self=null; visiblePoints.clear(); visibleGroups=List.of();
		if(members!=null){ members.close(); members=null; }
		if(provider!=null){ provider.clear(); provider.showFuzzArea(null); }
		if(overlay!=null){ overlay.clearPeople(); overlay.setSnapshot(null); overlay.setSampleSource(null); }
	}
	@Override public void refresh(){
		if(!active || destroyed || !sessionValid() || settingsRequest!=null || policyBlocked) return;
		if(reader!=null && personalDataAllowed()){
			if(provider!=null && provider.isReady() && provider.getCamera()!=null){
				onMapGesture(); queryCurrentViewport(); reader.refresh();
			}
			return;
		}
		attemptedProviders.clear();
		loadSettings(false);
	}
	private void loadSettings(boolean readPresence){
		if(!active || destroyed || !sessionValid()) return;
		if(policyBlocked){ onVisibilityInvalidated(); return; }
		MapProvider.CameraState saved=store.camera()!=null?store.camera():lastCamera;
		blockAccess(MapModels.Access.LOADING); overlay.showLoadingGate(); overlay.setBusy(true);
		int expected=generation;
		settingsRequest=MapRequest.negotiatedSettings().setCallback(new Callback<>(){
			@Override public void onSuccess(MapModels.Settings result){
				if(!live(expected)) return;
				settingsRequest=null;
				if(MapModels.accessFor(result)==MapModels.Access.READY){
					lastCamera=saved;
					allowInitialFix=readPresence && saved==null && store.firstEntry();
					firstCameraPending=allowInitialFix && result.capabilities!=null && result.capabilities.mapSync==1;
				}
				if(applySettings(result) && personalDataAllowed()){
					if(lastCamera!=null && provider!=null) moveCamera(lastCamera);
					if(firstCameraPending) main.postDelayed(initialCamera,1200);
					if(reader!=null){
						if(firstCameraPending) requestDeviceLocation(!result.active && MapModels.canPublishDeviceLocation(result));
						else queryCurrentViewport();
					}else if(readPresence) readSelf();
					else queryCurrentViewport();
				}
			}
			@Override public void onError(ErrorResponse error){ if(live(expected)){ settingsRequest=null; showError(error); } }
		}).exec(accountID);
	}
	/** Consent is checked before verification: even a decorative base map must await SDK authorization. */
	private boolean applySettings(MapModels.Settings result){
		settings=result; overlay.setBusy(false);
		if(result==null || result.consent==null || !MapModels.CONSENT_VERSION.equals(result.consent.version)){
			failAccess(getString(R.string.map_ui_protocol_failed)); return false;
		}
		overlay.updateSettings(result); overlay.setMessage("",false); access=MapModels.accessFor(result);
		if(access==MapModels.Access.CONSENT){
			providerState=null;
			if(provider!=null){ provider.onPause(); provider.destroy(); provider=null; overlay.mapHost().removeAllViews(); }
			overlay.showConsent(); return false;
		}
		if(access==MapModels.Access.VISIBILITY){
			providerState=null; lastCamera=null; overlay.showVisibilityGate();
			// Do not expose the previous SDK frame while an asynchronous camera reset is pending.
			if(provider!=null){ provider.onPause(); provider.destroy(); provider=null; overlay.mapHost().removeAllViews(); }
			attemptedProviders.clear(); startProvider(preferredProvider);
			return false;
		}
		if(access==MapModels.Access.VERIFICATION){
			// No personal markers, saved SDK camera state, viewport reads, permission request or upload.
			providerState=null; lastCamera=null; overlay.showVerificationGate();
			// Recreate instead of sampling a previous verified user's rendered frame.
			if(provider!=null){ provider.onPause(); provider.destroy(); provider=null; overlay.mapHost().removeAllViews(); }
			attemptedProviders.clear(); startProvider(preferredProvider);
			return false;
		}
		if(result.capabilities!=null && result.capabilities.mapSync==1){
			store.remember(result,lastCamera);
			reader=new FriendMapReader(accountID,store,mapHost);
			self=result.active && !"hidden".equals(result.visibility)?result.point:null;
		}
		overlay.hideAccessGate();
		if(provider==null) startProvider(preferredProvider);
		else{ provider.onResume(); publishProviderBackdrop(); scheduleSnapshot(); }
		return personalDataAllowed();
	}
	private MapProvider.CameraState neutralCamera(){ return new MapProvider.CameraState(18,73,54,135,35,105,5,null); }
	@Override public void consent(){
		if(!active || access!=MapModels.Access.CONSENT || settings==null || settings.consent==null
				|| !MapModels.CONSENT_VERSION.equals(settings.consent.version) || !overlay.canSubmitConsent()) return;
		saveSettings(Map.of("consent_version",MapModels.CONSENT_VERSION),this::readSelf);
	}
	@Override public void privacy(){ UiUtils.launchWebBrowser(getActivity(),"https://abdl-space.top/privacy"); }
	@Override public void verification(){
		if(!active || access!=MapModels.Access.VERIFICATION) return;
		returningFromGate=true;
		Bundle args=new Bundle(); args.putString("account",accountID); Nav.go(getActivity(),BabyVerificationFragment.class,args);
	}
	private void startProvider(String preferred){
		if(!baseMapAllowed()) return;
		closeOverviewPage();
		String chosen=MapProviderRegistry.next(MapProviderRegistry.available(),"auto".equals(preferred)?"baidu":preferred,attemptedProviders);
		MapProvider.CameraState camera=provider==null?lastCamera:provider.getCamera();
		if(!personalDataAllowed()){ camera=neutralCamera(); providerState=null; }
		clearSnapshotWork(); publishBackdrop(null,null);
		if(provider!=null){ provider.onPause(); provider.destroy(); provider=null; }
		overlay.mapHost().removeAllViews(); overlay.setSnapshot(null); overlay.setSampleSource(null);
		if(chosen==null){ failAccess(getString(R.string.map_presence_provider_unavailable)); return; }
		attemptedProviders.add(chosen);
		try{
			MapProvider current=MapProviderRegistry.create(getActivity(),chosen); provider=current;
			current.onCreate(providerState); providerState=null;
			overlay.mapHost().addView(current.getView(),new ViewGroup.LayoutParams(-1,-1));
			current.initialize(this);
			// initialize may synchronously fail and replace/destroy this provider.
			if(provider!=current || !baseMapAllowed()) return;
			current.renderSafe(visiblePoints); current.onResume(); overlay.setProvider(chosen);
			if(camera!=null) moveCamera(camera);
			publishProviderBackdrop(); scheduleSnapshot();
		}catch(RuntimeException | LinkageError error){ onProviderError("sdk_init_failed"); }
	}
	@Override public void provider(String id){ if(!personalDataAllowed()) return; preferredProvider=id; attemptedProviders.clear(); startProvider(id); }
	private void readSelf(){
		if(!personalDataAllowed()) return;
		if(reader!=null){ queryCurrentViewport(); return; }
		int expected=generation; if(presenceRequest!=null) presenceRequest.cancel();
		presenceRequest=MapRequest.mine().setCallback(new Callback<>(){
			@Override public void onSuccess(MapModels.Presence result){
				if(!live(expected) || !personalDataAllowed()) return;
				presenceRequest=null;
				boolean existing=result.active && result.point!=null;
				if(existing && !"hidden".equals(settings.visibility)){ self=result.point; if(provider!=null) provider.showFuzzArea(self); }
				queryCurrentViewport();
				if(allowInitialFix) requestDeviceLocation(!existing && MapModels.canPublishDeviceLocation(settings));
			}
			@Override public void onError(ErrorResponse error){ if(live(expected)){ presenceRequest=null; showError(error); } }
		}).exec(accountID);
	}
	@Override public void locate(){
		if(!personalDataAllowed()) return;
		allowInitialFix=false; requestDeviceLocation(false);
	}
	@Override public void publishLocation(){
		if(!personalDataAllowed() || !MapModels.canPublishDeviceLocation(settings) || presenceRequest!=null) return;
		allowInitialFix=false; requestDeviceLocation(true);
	}
	private void requestDeviceLocation(){ allowInitialFix=false; requestDeviceLocation(MapModels.canPublishDeviceLocation(settings)); }
	private void requestDeviceLocation(boolean publish){
		if(!personalDataAllowed()) return;
		if(awaitingPermission) return;
		boolean automatic=allowInitialFix;
		allowInitialFix=false; initialLocation=automatic;
		publishOnLocation=publish && MapModels.canPublishDeviceLocation(settings);
		if(!MapDeviceLocation.permitted(getActivity())){
			boolean requested=getActivity().getSharedPreferences("map_permissions",Context.MODE_PRIVATE).getBoolean("requested",false);
			if(requested && !shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION) && !shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_COARSE_LOCATION)){
				overlay.setMessage(getString(R.string.map_presence_permission_needed),false);
				if(!automatic) startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.fromParts("package",getActivity().getPackageName(),null)));
				else initialCamera.run();
			}else{
				getActivity().getSharedPreferences("map_permissions",Context.MODE_PRIVATE).edit().putBoolean("requested",true).apply();
				awaitingPermission=true;
				requestPermissions(new String[]{Manifest.permission.ACCESS_COARSE_LOCATION,Manifest.permission.ACCESS_FINE_LOCATION},LOCATION_REQUEST);
			}
			return;
		}
		if(locationRequest!=null) locationRequest.cancel();
		int expected=generation,fix=++locationGeneration; boolean shouldPublish=publishOnLocation;
		if(!automatic) overlay.setBusy(true);
		overlay.setMessage(getString(R.string.map_presence_locating),false);
		locationRequest=MapDeviceLocation.once(getActivity(),location->{
			if(!live(expected) || !personalDataAllowed() || fix!=locationGeneration) return;
			initialLocation=false; firstCameraPending=false; main.removeCallbacks(initialCamera);
			locationRequest=null; overlay.setBusy(false);
			if(location==null){ overlay.setMessage(getString(R.string.map_presence_location_failed),false); queryCurrentViewport(); return; }
			centerOnDevice(location.getLatitude(),location.getLongitude());
			if(shouldPublish && MapModels.canPublishDeviceLocation(settings)) upload(location.getLatitude(),location.getLongitude(),"device");
			else{ overlay.setMessage(getString(R.string.map_presence_local_location),false); queryCurrentViewport(); }
		});
	}
	@Override public void onRequestPermissionsResult(int code,String[] permissions,int[] results){
		super.onRequestPermissionsResult(code,permissions,results);
		if(code==LOCATION_REQUEST && personalDataAllowed() && awaitingPermission){
			awaitingPermission=false;
			if(MapDeviceLocation.permitted(getActivity())){ allowInitialFix=initialLocation; requestDeviceLocation(publishOnLocation); }
			else{ initialLocation=false; initialCamera.run(); overlay.setMessage(getString(R.string.map_presence_permission_needed),false); }
		}
	}
	private void upload(double lat,double lng,String mode){
		if(!personalDataAllowed() || "hidden".equals(settings.visibility) || !mode.equals(settings.locationMode)
				|| ("pinned".equals(mode) && !settings.canChooseLocation)) return;
		int expected=generation; Map<String,Object> body=new HashMap<>(); body.put("latitude",lat); body.put("longitude",lng);
		body.put("coordinate_system","wgs84"); body.put("location_mode",mode); body.put("settings_version",settings.settingsVersion);
		if(presenceRequest!=null) presenceRequest.cancel(); overlay.setBusy(true);
		presenceRequest=MapRequest.updatePresence(body).setCallback(new Callback<>(){
			@Override public void onSuccess(MapModels.Presence result){
				if(!live(expected) || !personalDataAllowed()) return;
				presenceRequest=null; self=result.point;
				if(result.settingsVersion>0) settings.settingsVersion=result.settingsVersion;
				settings.currentRegion=result.currentRegion!=null?result.currentRegion:self==null?null:self.region;
				settings.locationMode=mode; settings.active=result.active; settings.point=result.point;
				if(reader!=null){
					reader.close(); store.discardTiles(); clearPeople(); self=result.point;
					store.remember(settings,lastCamera); reader=new FriendMapReader(accountID,store,mapHost);
				}
				overlay.setBusy(false); overlay.setMessage(result.active?getString(R.string.map_sync_published):"",false);
				overlay.updateSettings(settings); if(picking) cancelPin(); centerOnSelf(); queryCurrentViewport();
			}
			@Override public void onError(ErrorResponse error){ if(live(expected)){ presenceRequest=null; overlay.setBusy(false); showError(error); } }
		}).exec(accountID);
	}
	/** Raw device coordinates are used only for the local camera, never a self marker or fuzz circle. */
	private void centerOnDevice(double lat,double lng){
		if(!personalDataAllowed() || provider==null) return;
		lastCamera=new MapProvider.CameraState(lat-.05,lng-.05,lat+.05,lng+.05,lat,lng,11,null);
		moveCamera(lastCamera);
	}
	private void centerOnSelf(){
		if(!personalDataAllowed() || self==null || provider==null) return;
		MapProvider.CameraState camera=new MapProvider.CameraState(self.lat-.05,self.lng-.05,self.lat+.05,self.lng+.05,self.lat,self.lng,11,null);
		lastCamera=camera; moveCamera(camera); provider.showFuzzArea(self);
	}
	@Override public void visibility(String value){
		if(!personalDataAllowed() || !MapModels.validVisibility(value)) return;
		if(!MapModels.canChooseVisibility(settings,value)){ visibilitySponsor(); return; }
		writeVisibility(value,true);
	}
	@Override public void confirmVisibility(String value){
		if(!visibilityGateAllowed() || !MapModels.validVisibility(value)) return;
		if(!MapModels.canConfirmVisibility(settings,value)){ visibilitySponsor(); return; }
		writeVisibility(value,true);
	}
	private boolean canRetract(){
		return active && !destroyed && sessionValid() && settingsRequest==null
				&& (personalDataAllowed() || access==MapModels.Access.VERIFICATION || access==MapModels.Access.ERROR);
	}
	@Override public void stopAppearance(){
		if(!canRetract()) return;
		// Safety withdrawal bypasses consent/verification/sponsorship gates, like the server.
		writeVisibility("hidden",false);
	}
	@Override public void stopService(){
		if(!canRetract() || stopServiceDialog!=null || settings==null) return;
		if(!MapModels.canStopService(settings)){ overlay.setMessage(getString(R.string.map_ui_stop_service_unsupported),false); return; }
		int expected=generation;
		stopServiceDialog=new M3AlertDialogBuilder(getActivity())
				.setTitle(R.string.map_ui_stop_service)
				.setMessage(R.string.map_ui_stop_service_confirm)
				.setPositiveButton(R.string.map_ui_stop_service,(dialog,which)->{ if(live(expected)) performStopService(); })
				.setNegativeButton(R.string.cancel,null)
				.create();
		stopServiceDialog.setOnDismissListener(dialog->stopServiceDialog=null);
		stopServiceDialog.show();
	}
	private void performStopService(){
		if(!canRetract() || !MapModels.canStopService(settings)) return;
		long previousVersion=settings.settingsVersion;
		blockAccess(MapModels.Access.LOADING); overlay.showLoadingGate(); overlay.setBusy(true);
		if(provider!=null) provider.onPause();
		int expected=generation;
		settingsRequest=MapRequest.stopService().setCallback(new Callback<>(){
			@Override public void onSuccess(MapModels.Settings result){
				if(!live(expected)) return;
				settingsRequest=null;
				// Never treat an old hide-only or malformed response as a completed service reset.
				if(result==null || result.consent==null || result.consent.accepted
						|| !MapModels.CONSENT_VERSION.equals(result.consent.version) || !"hidden".equals(result.visibility)
						|| result.visibilityConfirmed || result.active || result.point!=null
						|| !MapModels.canStopService(result) || result.settingsVersion<=previousVersion){
					failAccess(getString(R.string.map_ui_stop_service_failed)); return;
				}
				blockAccess(MapModels.Access.LOADING);
				applySettings(result); // Fresh server consent=false destroys this account's SDK and reopens the introduction.
			}
			@Override public void onError(ErrorResponse error){
				if(!live(expected)) return;
				settingsRequest=null;
				int status=error instanceof MastodonErrorResponse response?response.httpStatus:-1;
				failAccess(getString(status==404 || status==405 || status==501?R.string.map_ui_stop_service_unsupported:R.string.map_ui_stop_service_failed));
			}
		}).exec(accountID);
	}
	private boolean visibilityGateAllowed(){
		return active && !destroyed && sessionValid() && consentAccepted() && settings.babyVerified && access==MapModels.Access.VISIBILITY;
	}
	private void writeVisibility(String value,boolean confirm){
		boolean firstChoice=confirm && !settings.visibilityConfirmed;
		boolean enable=confirm && !"hidden".equals(value) && "hidden".equals(settings.visibility);
		Map<String,Object> changes=new HashMap<>(); changes.put("visibility",value);
		// Every explicit visibility choice (not just first use) carries the server's intent flag.
		if(confirm){
			changes.put("visibility_confirmed",true);
			if("pinned".equals(settings.locationMode) && !settings.canChooseLocation && !"hidden".equals(value))
				changes.put("location_mode","device");
		}
		saveSettings(changes,()->{
			if(firstChoice) store.firstEntry();
			// Reconfirming or narrowing an existing display is not a request to share a new fix.
			if(confirm && (firstChoice || enable) && !settings.active && settings.point==null){
				requestDeviceLocation(enable && MapModels.canPublishDeviceLocation(settings));
			}
			queryCurrentViewport();
		});
	}
	@Override public void precision(String value){
		if(!personalDataAllowed() || !MapModels.validPrecision(value)) return;
		if(!MapModels.canChoosePrecision(settings,value)){ cityPrecisionSponsor(); return; }
		saveSettings(Map.of("precision_level",value),this::readSelf);
	}
	@Override public void anonymous(boolean value){ if(personalDataAllowed()) saveSettings(Map.of("anonymous",value),this::readSelf); }
	@Override public void useDeviceLocation(){ if(personalDataAllowed()) saveSettings(Map.of("location_mode","device"),this::requestDeviceLocation); }
	private void saveSettings(Map<String,Object> changes,Runnable done){
		boolean withdrawing="hidden".equals(changes.get("visibility")) && !changes.containsKey("visibility_confirmed");
		if(!active || destroyed || !sessionValid() || (!withdrawing && settings==null) || (!withdrawing && !personalDataAllowed()
				&& !(access==MapModels.Access.CONSENT && changes.containsKey("consent_version"))
				&& !(visibilityGateAllowed() && changes.containsKey("visibility")))) return;
		Map<String,Object> body=new HashMap<>(changes);
		if(!"hidden".equals(changes.get("visibility"))) body.put("settings_version",settings.settingsVersion);
		blockAccess(MapModels.Access.LOADING); overlay.showLoadingGate(); overlay.setBusy(true);
		int expected=generation;
		settingsRequest=MapRequest.updateSettings(body).setCallback(new Callback<>(){
			@Override public void onSuccess(MapModels.Settings result){
				if(!live(expected)) return;
				settingsRequest=null;
				if(withdrawing && (result==null || !"hidden".equals(result.visibility) || result.active || result.point!=null)){
					failAccess(getString(R.string.map_ui_protocol_failed)); return;
				}
				if(policyBlocked){
					settings=result; overlay.updateSettings(result); overlay.setBusy(false);
					onVisibilityInvalidated(); return;
				}
				if(applySettings(result)) done.run();
			}
			@Override public void onError(ErrorResponse error){ if(live(expected)){ settingsRequest=null; showError(error); } }
		}).exec(accountID);
	}
	@Override public void beginPin(){
		if(!personalDataAllowed()) return;
		if(!settings.canChooseLocation){ sponsor(); return; }
		if("hidden".equals(settings.visibility)){ overlay.setMessage(getString(R.string.map_ui_enable_first),false); return; }
		closeOverviewPage(); onMapGesture(); picking=true; overlay.showPin();
	}
	@Override public void confirmPin(){
		if(!personalDataAllowed() || !picking || provider==null || !settings.canChooseLocation) return;
		MapProvider.CameraState camera=provider.getCamera(); if(camera==null) return;
		double lat=camera.centerLat(),lng=camera.centerLng();
		if("pinned".equals(settings.locationMode)) upload(lat,lng,"pinned");
		else saveSettings(Map.of("location_mode","pinned"),()->upload(lat,lng,"pinned"));
	}
	@Override public void cancelPin(){ picking=false; if(overlay!=null) overlay.finishPin(); }
	@Override public void onLocationSelected(double lat,double lng){
		if(!personalDataAllowed()) return;
		if(!settings.canChooseLocation){ sponsor(); return; }
		beginPin(); if(picking && provider!=null) moveCamera(new MapProvider.CameraState(lat-.03,lng-.03,lat+.03,lng+.03,lat,lng,13,null));
	}
	@Override public boolean canInteract(MapModels.Point point){
		return personalDataAllowed() && (reader==null || reader.canInteract()) && (members==null || members.contains(point));
	}
	private boolean shown(MapModels.Point point){
		return point!=null && (members!=null ? members.contains(point) : visiblePoints.contains(point)) && (reader==null || reader.canInteract());
	}
	private boolean groupActive(MapModels.Group group){
		return reader!=null && reader.canInteract() && group!=null && visibleGroups.contains(group) && !picking && !cameraMoving;
	}
	@Override public void onOverviewClusterClick(List<MapModels.Group> groups){
		if(groups==null || groups.isEmpty()) return;
		for(MapModels.Group group:groups) if(!groupActive(group)) return;
		closeOverviewPage(); overlay.showOverviewCluster(groups);
	}
	@Override public void onOverviewClick(MapModels.Group group){
		if(!groupActive(group) || provider==null || !provider.isReady()) return;
		closeOverviewPage();
		int level=Integer.parseInt(group.key.substring(0,group.key.indexOf('/')));
		MapProvider.CameraState camera=provider.getCamera();
		if(!group.exact && level<12 && camera!=null && camera.zoom()<20){
			moveCamera(new MapProvider.CameraState(group.lat,group.lng,group.lat,group.lng,group.lat,group.lng,Math.min(20,camera.zoom()+2),null));
			return;
		}
		members=new FriendMapMembers(accountID,settings.settingsVersion,group,new FriendMapMembers.Host(){
			@Override public boolean active(FriendMapMembers source){ return source==members && groupActive(group); }
			@Override public void show(List<MapModels.Point> people,long count,boolean previous,boolean next){
				overlay.setMessage("",false);
				overlay.showOverviewPage(people,count,previous,next);
			}
			@Override public void dismiss(ErrorResponse error,boolean stale){
				closeOverviewPage();
				if(!personalDataAllowed() || reader==null) return;
				if(error instanceof MastodonErrorResponse e && (e.httpStatus==401 || e.httpStatus==403)) showError(error);
				else if(stale) reader.invalidate();
				else overlay.setMessage(getString(R.string.map_sync_retry),false);
			}
		});
		overlay.setMessage(getString(R.string.map_render_loading),false);
		members.turn(true);
	}
	@Override public void overviewPage(boolean next){ if(members!=null) members.turn(next); }
	@Override public void closeOverviewPage(){
		if(members==null) return;
		members.close(); members=null;
		if(overlay!=null){ overlay.dismissOverviewPage(); overlay.setMessage("",false); }
	}
	@Override public void onClusterClick(List<MapModels.Point> members,boolean expandList){
		if(!personalDataAllowed() || provider==null || members==null || members.isEmpty() || reader!=null && !reader.canInteract()) return;
		if(!new HashSet<>(visiblePoints).containsAll(members)) return;
		MapProvider.CameraState camera=provider.getCamera();
		if(expandList || camera==null || camera.zoom()>=20){ overlay.showCluster(members); return; }
		double lat=0,x=0,y=0;
		for(MapModels.Point p:members){ lat+=p.lat; x+=Math.cos(Math.toRadians(p.lng)); y+=Math.sin(Math.toRadians(p.lng)); }
		lat/=members.size(); double lng=Math.toDegrees(Math.atan2(y,x));
		moveCamera(new MapProvider.CameraState(lat,lng,lat,lng,lat,lng,Math.min(20,camera.zoom()+2),null));
	}
	@Override public void focus(MapModels.Point point){
		if(!personalDataAllowed() || provider==null || !shown(point) || members!=null) return;
		moveCamera(new MapProvider.CameraState(point.lat-.03,point.lng-.03,point.lat+.03,point.lng+.03,point.lat,point.lng,13,null));
		provider.selectPoint(point.id); provider.showFuzzArea(point);
	}
	@Override public void profile(MapModels.Point point){
		if(!personalDataAllowed() || !shown(point) || point.anonymous || point.account==null || point.account.id==null) return;
		Bundle args=new Bundle(); args.putString("account",accountID); args.putString("profileAccountID",point.account.id); Nav.go(getActivity(),ProfileFragment.class,args);
	}
	@Override public void onMarkerClick(MapModels.Point point){ if(personalDataAllowed() && shown(point)){ focus(point); overlay.showPerson(point); } }
	@Override public void sponsor(){
		if(personalDataAllowed()) showSponsorNotice(R.string.map_presence_pin,R.string.map_presence_sponsor_body);
	}
	@Override public void visibilitySponsor(){
		if(personalDataAllowed() || visibilityGateAllowed()) showSponsorNotice(R.string.map_ui_visibility,R.string.map_presence_visibility_sponsor_body);
	}
	@Override public void cityPrecisionSponsor(){
		if(personalDataAllowed()) showSponsorNotice(R.string.map_ui_precision,R.string.map_presence_city_precision_sponsor_body);
	}
	private void showSponsorNotice(int title,int body){
		if(sponsorSheet!=null) return;
		sponsorSheet=new SponsorNoticeSheet(getActivity(),getString(title),getString(body),null,null,()->{
			returningFromGate=true;
			Bundle args=new Bundle(); args.putString("account",accountID); Nav.go(getActivity(),SponsorCenterFragment.class,args);
		});
		sponsorSheet.setOnDismissListener(dialog->sponsorSheet=null); sponsorSheet.show();
	}
	private void invalidateCameraSnapshot(){
		snapshotGeneration++; snapshotPending=false;
		if(snapshotDebounce!=null) main.removeCallbacks(snapshotDebounce);
	}
	private void moveCamera(MapProvider.CameraState camera){
		invalidateCameraSnapshot();
		provider.setCamera(camera);
		// Both SDKs use a non-animated move here; an unchanged camera may emit no idle callback.
		scheduleSnapshot();
	}
	@Override public void onMapReady(){
		if(!baseMapAllowed() || provider==null) return;
		cameraMoving=false;
		publishProviderBackdrop();
		if(personalDataAllowed() && lastCamera!=null) moveCamera(lastCamera);
		scheduleSnapshot(); queryCurrentViewport();
	}
	@Override public void onMapGesture(){
		if(!personalDataAllowed()) return;
		firstCameraPending=false; allowInitialFix=false; main.removeCallbacks(initialCamera);
		if(initialLocation){
			locationGeneration++; initialLocation=false; awaitingPermission=false; publishOnLocation=false;
			if(locationRequest!=null){ locationRequest.cancel(); locationRequest=null; }
			overlay.setMessage("",false);
		}
	}
	@Override public void onCameraMove(){
		if(!baseMapAllowed()) return;
		closeOverviewPage();
		cameraMoving=true; invalidateCameraSnapshot();
		if(viewportDebounce!=null) main.removeCallbacks(viewportDebounce);
		if(reader!=null) reader.moving();
		publishProviderBackdrop();
		if(overlay!=null && personalDataAllowed()) overlay.onCameraMoved();
	}
	public View getMapSampleView(){ return baseMapAllowed() && provider!=null?provider.getSampleSource():null; }
	@Override public void onCameraIdle(MapProvider.CameraState camera){
		if(!baseMapAllowed()) return;
		cameraMoving=false; snapshotGeneration++;
		publishProviderBackdrop();
		if(overlay!=null && personalDataAllowed()) overlay.onCameraMoved();
		scheduleSnapshot(); scheduleViewport(camera);
	}
	private void scheduleViewport(MapProvider.CameraState camera){
		if(camera==null || !personalDataAllowed() || picking || cameraMoving || firstCameraPending || provider==null) return;
		if(viewportDebounce!=null) main.removeCallbacks(viewportDebounce);
		MapProvider.CameraState area=provider.coverageCamera(camera);
		if(area==null) return;
		if(reader!=null){
			lastCamera=area; store.remember(settings,area);
			reader.viewport(area); return;
		}
		if(area.equals(lastCamera) && !visiblePoints.isEmpty() && viewportRequest==null) return;
		if(viewportRequest!=null){ queryGeneration++; viewportRequest.cancel(); viewportRequest=null; }
		overlay.setReadState(false,true,false,false,0);
		viewportDebounce=()->queryViewport(area); main.postDelayed(viewportDebounce,400);
	}
	private void queryCurrentViewport(){ if(personalDataAllowed() && provider!=null && provider.isReady()) scheduleViewport(provider.getCamera()); }
	private void queryViewport(MapProvider.CameraState camera){
		if(!personalDataAllowed()) return;
		if(reader!=null || cameraMoving || picking) return;
		if(viewportRequest!=null) viewportRequest.cancel(); int expected=generation,query=++queryGeneration;
		boolean wraps=camera.minLng()>camera.maxLng();
		// A legacy viewport cannot span the date line. Never merge two independently anonymised replies.
		double west=wraps && camera.centerLng()<0?-180:camera.minLng();
		double east=wraps && camera.centerLng()>=0?180:camera.maxLng();
		viewportRequest=MapRequest.list(camera.minLat(),west,camera.maxLat(),east,camera.centerLat(),camera.centerLng(),null,camera.zoom(),100).setCallback(new Callback<>(){
			@Override public void onSuccess(MapModels.PresenceList result){
				if(!live(expected) || !personalDataAllowed() || query!=queryGeneration || provider==null) return;
				viewportRequest=null; lastCamera=camera;
				if(!visiblePoints.isEmpty()) clearPeople();
				List<MapModels.Point> filtered=provider.visiblePoints(result.points,camera);
				visiblePoints.clear(); visiblePoints.addAll(filtered);
				provider.renderSafe(visiblePoints); overlay.setPoints(visiblePoints);
				overlay.setReadState(!wraps && result.points.size()<100 && result.nextCursor==null && result.clusters!=null && result.clusters.isEmpty() && provider.isProjectionComplete(),false,false,false,System.currentTimeMillis());
				publishProviderBackdrop(); scheduleSnapshot();
			}
			@Override public void onError(ErrorResponse error){ if(!live(expected) || query!=queryGeneration) return; viewportRequest=null; showError(error); }
		}).exec(accountID);
	}
	private void showError(ErrorResponse error){
		if(overlay==null) return;
		if(error instanceof MapRequest.MapErrorResponse mapError && ("map_settings_changed".equals(mapError.code)
				|| "map_verification_required".equals(mapError.code) || "map_baby_verification_required".equals(mapError.code)
				|| "map_consent_required".equals(mapError.code) || "map_visibility_confirmation_required".equals(mapError.code)
				|| "map_visibility_sponsor_required".equals(mapError.code) || "map_sponsor_required".equals(mapError.code))){
			// Re-read current gates/settings, never replay a stale setting write or location upload.
			loadSettings(false); return;
		}
		int status=error instanceof MastodonErrorResponse response?response.httpStatus:-1;
		int message=status==404?R.string.map_ui_not_deployed:status==401?R.string.map_ui_login_required:status>=500?R.string.map_ui_server_failed:status<0?R.string.map_ui_network_failed:R.string.map_ui_protocol_failed;
		failAccess(getString(message));
	}
	private void failAccess(CharSequence message){
		blockAccess(MapModels.Access.ERROR);
		if(overlay!=null){ overlay.setBusy(false); overlay.showErrorGate(message); }
	}
	@Override public void onProviderError(String code){ if(baseMapAllowed()){ overlay.setMessage(getString(R.string.map_presence_switching),false); startProvider(preferredProvider); } }
	@Override public void panelChanged(int top,int bottom){ if(provider!=null) provider.setContentInsets(top,bottom); }
	private void scheduleSnapshot(){
		if(cameraMoving || !baseMapAllowed() || provider==null || !provider.isReady()
				|| (mapBackdropListener==null && access!=MapModels.Access.VERIFICATION && !GlobalUserPreferences.isIosLiquidNavigationEnabled())) return;
		snapshotPending=true;
		if(snapshotBusy) return;
		int sample=snapshotGeneration;
		if(snapshotDebounce!=null) main.removeCallbacks(snapshotDebounce);
		snapshotDebounce=()->sampleMap(sample); main.postDelayed(snapshotDebounce,300);
	}
	private void sampleMap(int sample){
		if(cameraMoving || sample!=snapshotGeneration || !baseMapAllowed() || provider==null || !provider.isReady()) return;
		if(snapshotBusy){ snapshotPending=true; return; }
		snapshotPending=false;
		MapProvider current=provider;
		publishProviderBackdrop();
		View source=backdropSource;
		if(source==null) return;
		int expected=generation,stable=snapshotGeneration,request=++snapshotRequest; snapshotBusy=true;
		snapshotTimeout=()->{
			if(live(expected) && current==provider && request==snapshotRequest){
				snapshotRequest++; snapshotBusy=false; publishProviderBackdrop();
				if(snapshotPending || stable!=snapshotGeneration) scheduleSnapshot();
			}
		}; main.postDelayed(snapshotTimeout,2500);
		current.requestSnapshot(bitmap->main.post(()->{
			if(!live(expected) || !baseMapAllowed() || current!=provider || request!=snapshotRequest) return;
			snapshotRequest++; snapshotBusy=false; if(snapshotTimeout!=null) main.removeCallbacks(snapshotTimeout);
			publishProviderBackdrop();
			if(cameraMoving || stable!=snapshotGeneration || source!=backdropSource){ scheduleSnapshot(); return; }
			Bitmap safe=bitmap!=null && !bitmap.isRecycled()?bitmap:null;
			if(safe!=null){ overlay.setSnapshot(safe); publishBackdrop(source,safe); }
			if(snapshotPending) scheduleSnapshot();
		}));
	}
	private void clearSnapshotWork(){
		snapshotGeneration++; snapshotRequest++; snapshotBusy=false; snapshotPending=false; cameraMoving=false;
		if(snapshotDebounce!=null) main.removeCallbacks(snapshotDebounce); if(snapshotTimeout!=null) main.removeCallbacks(snapshotTimeout);
	}
	private void cancelAll(){
		if(reader!=null){ reader.close(); reader=null; }
		locationGeneration++; allowInitialFix=false; initialLocation=false; awaitingPermission=false; publishOnLocation=false; firstCameraPending=false;
		main.removeCallbacks(initialCamera);
		if(viewportDebounce!=null) main.removeCallbacks(viewportDebounce);
		for(MastodonAPIRequest<?> request:new MastodonAPIRequest<?>[]{settingsRequest,presenceRequest,viewportRequest}) if(request!=null) request.cancel();
		settingsRequest=presenceRequest=viewportRequest=null;
		if(locationRequest!=null){ locationRequest.cancel(); locationRequest=null; }
	}
	public boolean hasBackAction(){ return overlay!=null && overlay.hasBackAction(); }
	public boolean onBackPressed(){ return overlay!=null && overlay.onBackPressed(); }
	@Override public void onStart(){ super.onStart(); if(provider!=null && active) provider.onStart(); }
	@Override public void onResume(){ super.onResume(); resumed=true; updateActivityState(); refreshAfterGate(); }
	@Override protected void onShown(){
		super.onShown();
		if(active && overlay!=null && settingsRequest==null){
			if(!returningFromGate && reader!=null && store.resume(SystemClock.elapsedRealtime())!=null) return;
			returningFromGate=false; loadSettings(false);
		}
	}
	private void refreshAfterGate(){
		if(returningFromGate && active && overlay!=null){ returningFromGate=false; loadSettings(false); }
	}
	@Override public void onPause(){ resumed=false; updateActivityState(); super.onPause(); }
	@Override public void onSaveInstanceState(Bundle state){
		super.onSaveInstanceState(state); state.putString("map_provider",preferredProvider);
	}
	@Override public void onLowMemory(){
		super.onLowMemory(); closeOverviewPage(); clearSnapshotWork(); publishBackdrop(null,null);
		if(overlay!=null) overlay.onLowMemory();
		if(provider!=null) provider.onLowMemory();
		if(reader!=null) reader.trim(); else if(store!=null && !active) store.clear();
	}
	@Override public void onDestroyView(){
		if(overlay!=null) E.unregister(this);
		if(removeMapObserver!=null){ removeMapObserver.run(); removeMapObserver=null; }
		if(gateObserver!=null){ gateObserver.cancel(); gateObserver=null; }
		destroyed=true; updateActivityState(); generation++; cancelAll(); clearSnapshotWork(); publishBackdrop(null,null); main.removeCallbacksAndMessages(null);
		if(sponsorSheet!=null){ sponsorSheet.dismiss(); sponsorSheet=null; }
		if(provider!=null){ provider.destroy(); provider=null; } if(overlay!=null){ overlay.dispose(); overlay=null; }
		attemptedProviders.clear(); super.onDestroyView();
	}
}
