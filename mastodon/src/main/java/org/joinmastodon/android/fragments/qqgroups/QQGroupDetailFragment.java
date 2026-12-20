package org.joinmastodon.android.fragments.qqgroups;

import android.app.AlertDialog;
import android.app.Fragment;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import org.joinmastodon.android.R;
import org.joinmastodon.android.api.MastodonErrorResponse;
import org.joinmastodon.android.api.requests.qqgroups.QQGroupRequest;
import org.joinmastodon.android.api.session.AccountSession;
import org.joinmastodon.android.api.session.AccountSessionManager;
import org.joinmastodon.android.api.session.ContentAccessCoordinator;
import org.joinmastodon.android.fragments.qqgroups.QQGroupReadDiagnostic.Phase;
import org.joinmastodon.android.qqgroups.QQGroupRetirements;
import org.joinmastodon.android.qqgroups.QQGroupSource;

import java.io.IOException;
import java.util.Locale;
import java.util.Objects;

import me.grishka.appkit.FragmentStackActivity;
import me.grishka.appkit.Nav;
import me.grishka.appkit.api.Callback;
import me.grishka.appkit.api.ErrorResponse;
import me.grishka.appkit.fragments.WindowInsetsAwareFragment;
import me.grishka.appkit.utils.V;

public class QQGroupDetailFragment extends Fragment implements WindowInsetsAwareFragment{
	private enum Screen{ LOADING, READY, ERROR, ACCOUNT_UNAVAILABLE, REMOVED }
	private record Ready(String number,Uri join){}

	interface Reader{
		void start();
		void close();
	}
	interface PageListener{
		boolean active();
		void onIdentityLost();
		void onPage(QQGroupRendered data,String resolved,Drawable avatar,Drawable cover,Drawable qr,boolean settled);
		void onFailure(boolean verification);
	}

	private final Handler ui=new Handler(Looper.getMainLooper());
	private QQGroupDetailView root;
	private String account,groupID,scope;
	private AccountSession session;
	private ContentAccessCoordinator.Owner owner;
	private ContentAccessCoordinator.Cancelable gateSubscription;
	private SharedPreferences accountPreferences;
	private QQGroupRequest<QQGroupRequest.Invite> inviteRequest;
	private QQGroupRequest<QQGroupRequest.Receipt> reportRequest;
	private QQGroupReadDiagnostic diagnostic;
	private Reader reader;
	private Screen screen;
	private Ready ready;
	private AlertDialog dialog;
	private int generation;
	private boolean closing;
	private Runnable retirementSubscription;

	private final SharedPreferences.OnSharedPreferenceChangeListener accountListener=(prefs,key)->{
		if("lastActiveAccount".equals(key)) ui.post(()->{ if(root!=null && !currentSession()) finish(); });
	};

	@Override public void onCreate(Bundle state){
		super.onCreate(state);
		account=getArguments()==null ? null : getArguments().getString("account");
		String id=getArguments()==null ? null : getArguments().getString("groupID");
		groupID=QQGroupRequest.isDetailId(id) ? id.toLowerCase(Locale.ROOT) : null;
		session=account==null ? null : AccountSessionManager.getInstance().tryGetAccount(account);
		owner=QQGroupRequest.isSupported(session) ? session.getContentAccessCoordinator().capture() : null;
		if(owner!=null) scope=session.token.scope;
	}

	@Override public View onCreateView(LayoutInflater inflater,@Nullable ViewGroup container,Bundle state){
		root=(QQGroupDetailView)inflater.inflate(R.layout.fragment_qq_group_detail,container,false);
		root.actions(this::finish,this::launchQQ,this::copyGroupNumber,this::retry);
		root.setAssetAction(this::confirmAsset);
		closing=false;
		return root;
	}

	@Override public void onViewCreated(View view,Bundle state){
		super.onViewCreated(view,state);
		if(groupID==null || !currentSession()){
			showNotice(Screen.ACCOUNT_UNAVAILABLE,R.string.qq_group_detail_account_unavailable);
			return;
		}
		accountPreferences=getActivity().getSharedPreferences("account_manager",Context.MODE_PRIVATE);
		accountPreferences.registerOnSharedPreferenceChangeListener(accountListener);
		gateSubscription=session.getContentAccessCoordinator().observe(snapshot->{
			if(snapshot.withholdsContent() || !currentSession()) ui.post(()->{ if(root==view && !closing) finish(); });
		});
		retirementSubscription=QQGroupRetirements.observe(id->{
			if(root==view && !closing && groupID.equals(id) && screen!=Screen.REMOVED) showRemoved();
		});
		loadDetail();
	}

	@Override public void onApplyWindowInsets(WindowInsets insets){
		if(root==null) return;
		Insets bars=WindowInsetsCompat.toWindowInsetsCompat(insets,root).getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
		root.setPadding(bars.left,bars.top,bars.right,bars.bottom);
	}

	@Override public boolean wantsLightStatusBar(){ return root!=null && root.wantsLightBars(); }
	@Override public boolean wantsLightNavigationBar(){ return wantsLightStatusBar(); }

	@Override public void onResume(){
		super.onResume();
		if(root==null || closing) return;
		if(screen!=Screen.ACCOUNT_UNAVAILABLE && owner!=null && !currentSession()) finish();
		else updatePalette();
	}

	@Override public void onStop(){
		if(root!=null && !closing && (reader!=null || inviteRequest!=null)){
			diagnostic.event(Phase.SCREEN_STOPPED);
			cancelPending();
			showNotice(Screen.ERROR,R.string.qq_group_detail_interrupted);
		}
		super.onStop();
	}

	@Override public void onConfigurationChanged(Configuration configuration){
		super.onConfigurationChanged(configuration);
		if(root!=null){
			updatePalette();
			ViewCompat.requestApplyInsets(root);
		}
	}

	private void updatePalette(){
		if(root.refreshPalette() && getActivity() instanceof FragmentStackActivity stack) stack.invalidateSystemBarColors(this);
	}

	private boolean currentSession(){
		var sessions=AccountSessionManager.getInstance();
		return session!=null && account.equals(sessions.getLastActiveAccountID()) && sessions.tryGetAccount(account)==session
				&& owner!=null && owner.canFetchMedia() && session.token!=null && Objects.equals(scope,session.token.scope);
	}

	private boolean accepts(int token){
		if(root==null || closing || token!=generation) return false;
		if(currentSession()) return true;
		finish();
		return false;
	}

	private void retry(){ if(screen==Screen.ERROR) loadDetail(); }

	private void loadDetail(){
		if(root==null || closing) return;
		if(!currentSession()){ finish(); return; }
		cancelPending();
		if(QQGroupRetirements.isRemoved(groupID)){ showRemoved(); return; }
		screen=Screen.LOADING;
		root.showLoading();
		int token=generation;
		var attempt=new QQGroupReadDiagnostic();
		diagnostic=attempt;
		attempt.event(Phase.INVITE_REQUESTED);
		var request=QQGroupRequest.invite(groupID);
		inviteRequest=request;
		request.bindNBWSession(session);
		request.setNBWCancellationCleanup(()->{
			if(inviteRequest!=request || !accepts(token)) return;
			inviteRequest=null;
			attempt.event(Phase.INVITE_CANCELED);
			showNotice(Screen.ERROR,R.string.qq_group_detail_interrupted);
		});
		request.setCallback(new Callback<>(){
			@Override public void onSuccess(QQGroupRequest.Invite invite){
				if(inviteRequest!=request || !accepts(token)) return;
				inviteRequest=null;
				attempt.event(Phase.INVITE_RECEIVED);
				if(QQGroupRetirements.isRemoved(groupID)){ showRemoved(); return; }
				readOnDevice(token,invite);
			}
			@Override public void onError(ErrorResponse error){
				if(inviteRequest!=request || !accepts(token)) return;
				inviteRequest=null;
				int status=error instanceof MastodonErrorResponse response ? response.httpStatus : 0;
				boolean invalid=status>=200 && status<300;
				attempt.http(invalid ? Phase.INVITE_INVALID : Phase.INVITE_FAILED,status);
				if(QQGroupRequest.isRemoved(error)) showRemoved();
				else showNotice(Screen.ERROR,invalid ? R.string.qq_group_detail_invalid_invite : R.string.qq_group_detail_unavailable);
			}
		}).exec(account);
	}

	Reader createReader(QQGroupRequest.Invite invite,PageListener listener){ return new QQGroupPageReader(root,invite,listener,diagnostic); }

	private void readOnDevice(int token,QQGroupRequest.Invite invite){
		reader=createReader(invite,new PageListener(){
			private String destination;
			@Override public boolean active(){ return reader!=null && accepts(token); }
			@Override public void onIdentityLost(){
				if(!active()) return;
				clearReady();
				screen=Screen.LOADING;
				root.showLoading();
			}
			@Override public void onFailure(boolean verification){
				if(!active()) return;
				stopReader();
				showNotice(Screen.ERROR,verification ? R.string.qq_group_detail_verification_required : R.string.qq_group_detail_device_read_failed);
			}
			@Override public void onPage(QQGroupRendered data,String resolved,Drawable avatar,Drawable cover,Drawable qr,boolean settled){
				if(!active()) return;
				if(!invite.number.equals(data.number())){
					diagnostic.event(Phase.GROUP_MISMATCH);
					onFailure(false);
					return;
				}
				if(!QQGroupPageReader.isDestination(invite.url,resolved) || destination!=null && !destination.equals(resolved)){
					diagnostic.event(Phase.DESTINATION_REJECTED);
					onFailure(false);
					return;
				}
				if(ready==null){
					Uri join=QQGroupSource.qqJoinUriForShare(resolved,invite.number);
					if(join==null){
						diagnostic.event(Phase.JOIN_URI_REJECTED);
						onFailure(false);
						return;
					}
					destination=resolved;
					ready=new Ready(invite.number,join);
				}
				screen=Screen.READY;
				root.showRendered(data,settled,settled);
				if(avatar!=null || settled) root.setAvatar(avatar);
				if(cover!=null || settled) root.setCover(cover);
				if(!settled) return;
				diagnostic.event(Phase.SNAPSHOT_SETTLED);
				root.setQr(qr,qr==null ? null : ()->showQr(qr));
				stopReader();
				if(invite.canReport() && accepts(token)) report(token,invite,data);
			}
		});
		reader.start();
	}

	private void report(int token,QQGroupRequest.Invite invite,QQGroupRendered data){
		QQGroupRequest<QQGroupRequest.Receipt> request;
		var observation=data.observation();
		if(observation==null) return;
		try{ request=QQGroupRequest.observe(invite,observation); }
		catch(IOException | IllegalArgumentException invalid){ return; }
		reportRequest=request;
		request.bindNBWSession(session);
		request.setNBWCancellationCleanup(()->{ if(reportRequest==request) reportRequest=null; });
		diagnostic.event(Phase.OBSERVATION_REQUESTED);
		request.setCallback(new Callback<>(){
			@Override public void onSuccess(QQGroupRequest.Receipt receipt){
				if(reportRequest!=request || !accepts(token)) return;
				reportRequest=null;
				diagnostic.event(receipt.wasRecorded() ? Phase.OBSERVATION_RECORDED : Phase.OBSERVATION_SUPERSEDED);
			}
			@Override public void onError(ErrorResponse error){
				if(reportRequest!=request || !accepts(token)) return;
				reportRequest=null;
				int status=error instanceof MastodonErrorResponse response ? response.httpStatus : 0;
				boolean conflict=QQGroupRequest.isVersionConflict(error);
				diagnostic.http(conflict ? Phase.OBSERVATION_CONFLICT : Phase.OBSERVATION_FAILED,status);
				if(QQGroupRequest.isRemoved(error)) showRemoved();
				else if(conflict) showNotice(Screen.ERROR,R.string.qq_group_detail_invite_changed);
				else if(!QQGroupRequest.isObservationTicketInvalid(error) && (status==401 || status==403)) finish();
			}
		}).exec(account);
	}

	private Ready readyForAction(){
		if(!accepts(generation) || screen!=Screen.READY || !isResumed() || root.getWindowToken()==null) return null;
		if(QQGroupRetirements.isRemoved(groupID)){ showRemoved(); return null; }
		return ready;
	}

	private void copyGroupNumber(){
		Ready rendered=readyForAction();
		if(rendered==null) return;
		Context context=root.getContext();
		ClipboardManager clipboard=context.getSystemService(ClipboardManager.class);
		if(clipboard==null) return;
		clipboard.setPrimaryClip(ClipData.newPlainText(context.getString(R.string.qq_group_card_copy),rendered.number()));
		if(Build.VERSION.SDK_INT<33) Toast.makeText(context,R.string.qq_group_card_copied,Toast.LENGTH_SHORT).show();
	}

	private void launchQQ(){
		Ready rendered=readyForAction();
		if(rendered==null || reader!=null) return;
		Intent intent=new Intent(Intent.ACTION_VIEW,rendered.join());
		intent.addCategory(Intent.CATEGORY_BROWSABLE);
		intent.setPackage("com.tencent.mobileqq");
		try{ startActivity(intent); }
		catch(ActivityNotFoundException missing){ Toast.makeText(root.getContext(),R.string.qq_group_detail_qq_missing,Toast.LENGTH_SHORT).show(); }
		catch(SecurityException refused){ Toast.makeText(root.getContext(),R.string.qq_group_detail_qq_failed,Toast.LENGTH_SHORT).show(); }
	}

	private void showQr(Drawable drawable){
		if(readyForAction()==null || dialog!=null) return;
		ImageView image=new ImageView(root.getContext());
		image.setImageDrawable(drawable);
		image.setAdjustViewBounds(true);
		image.setPadding(V.dp(20),V.dp(20),V.dp(20),V.dp(20));
		image.setContentDescription(getString(R.string.qq_group_detail_qr));
		dialog=new AlertDialog.Builder(root.getContext()).setView(image).setPositiveButton(android.R.string.ok,null).create();
		dialog.setOnDismissListener(d->{ image.setImageDrawable(null); if(dialog==d) dialog=null; });
		dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
		dialog.show();
	}

	private void confirmAsset(String asset){
		Ready source=readyForAction();
		if(source==null || dialog!=null || reader!=null) return;
		int label=switch(asset){
			case "files" -> R.string.qq_group_detail_files;
			case "albums" -> R.string.qq_group_detail_albums;
			case "highlights" -> R.string.qq_group_detail_highlights;
			default -> 0;
		};
		if(label==0) return;
		dialog=new AlertDialog.Builder(root.getContext()).setMessage(getString(R.string.qq_group_detail_asset_prompt,getString(label)))
				.setNegativeButton(android.R.string.cancel,null)
				.setPositiveButton(R.string.qq_group_detail_open_qq,(d,which)->{ if(source==readyForAction()) launchQQ(); }).create();
		dialog.setOnDismissListener(d->{ if(dialog==d) dialog=null; });
		dialog.show();
	}

	private void showRemoved(){
		cancelPending();
		showNotice(Screen.REMOVED,R.string.qq_group_detail_removed);
		QQGroupRetirements.record(groupID);
	}

	private void showNotice(Screen next,int message){
		clearReady();
		screen=next;
		root.showNotice(message,next==Screen.ERROR,next==Screen.REMOVED);
	}

	private void clearReady(){
		ready=null;
		if(dialog!=null){ dialog.dismiss(); dialog=null; }
	}

	private void stopReader(){
		Reader old=reader;
		reader=null;
		if(old!=null) old.close();
	}

	private void cancelPending(){
		generation++;
		diagnostic=null;
		if(inviteRequest!=null){ inviteRequest.cancel(); inviteRequest=null; }
		if(reportRequest!=null){ reportRequest.cancel(); reportRequest=null; }
		stopReader();
		clearReady();
	}

	private void finish(){
		if(closing) return;
		closing=true;
		if(reader!=null || inviteRequest!=null) diagnostic.event(Phase.SCREEN_CLOSED);
		cancelPending();
		QQGroupDetailView view=root;
		if(view!=null) view.clear();
		// AppKit executes pending transactions synchronously; onResume can itself run inside one.
		ui.post(()->{ if(root==view && closing && isAdded()) Nav.finish(this); });
	}

	@Override public void onDestroyView(){
		closing=true;
		cancelPending();
		if(gateSubscription!=null){ gateSubscription.cancel(); gateSubscription=null; }
		if(retirementSubscription!=null){ retirementSubscription.run(); retirementSubscription=null; }
		if(accountPreferences!=null){ accountPreferences.unregisterOnSharedPreferenceChangeListener(accountListener); accountPreferences=null; }
		root.clear();
		root=null;
		super.onDestroyView();
	}
}
