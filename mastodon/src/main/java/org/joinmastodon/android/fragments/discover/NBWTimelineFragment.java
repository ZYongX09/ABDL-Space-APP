package org.joinmastodon.android.fragments.discover;

import android.net.Uri;

import org.joinmastodon.android.api.MastodonErrorResponse;
import org.joinmastodon.android.api.requests.timelines.GetNBWTimeline;
import org.joinmastodon.android.api.session.AccountSessionManager;
import org.joinmastodon.android.fragments.StatusListFragment;
import org.joinmastodon.android.model.FilterContext;
import org.joinmastodon.android.model.Status;
import org.joinmastodon.android.utils.ProvidesAssistContent;

import java.util.List;

import me.grishka.appkit.api.Callback;
import me.grishka.appkit.api.ErrorResponse;

public class NBWTimelineFragment extends StatusListFragment implements ProvidesAssistContent.ProvidesWebUri{
	private String maxID;

	@Override
	protected void doLoadData(int offset, int count){
		if(currentRequest!=null){
			if(offset>0 || !refreshing) return;
			currentRequest.cancel(); // A manual head refresh supersedes an in-flight older page.
		}
		var manager=AccountSessionManager.getInstance();
		var session=manager.tryGetAccount(accountID);
		if(session==null || !accountID.equals(manager.getLastActiveAccountID()) || !contentAccessOpen()){
			currentRequest=null; dataLoading=false;
			refreshDone();
			return;
		}
		var repository=session.getNBWForumOptionsRepository();
		var token=session.token;
		String accessToken=token==null ? null : token.accessToken;
		long generation=repository.getSnapshot().generation;
		GetNBWTimeline request=new GetNBWTimeline(offset==0 ? null : maxID,count,null,null);
		currentRequest=request;
		request.setNBWCancellationCleanup(()->{
			if(currentRequest!=request) return;
			if(list!=null) onError(new MastodonErrorResponse.SilentNBWError(getString(org.joinmastodon.android.R.string.nbw_timeline_temporarily_unavailable),503,null));
			else{ currentRequest=null; dataLoading=false; refreshDone(); }
		});
		request.setCallback(new Callback<>(){
			private boolean current(){
				if(currentRequest!=request || list==null || getActivity()==null) return false;
				if(contentAccessOpen() && session==manager.tryGetAccount(accountID) && accountID.equals(manager.getLastActiveAccountID())
						&& token!=null && session.token==token && java.util.Objects.equals(accessToken,token.accessToken)
						&& generation==repository.getSnapshot().generation) return true;
				currentRequest=null; dataLoading=false;
				refreshDone();
				return false;
			}
			@Override public void onSuccess(List<Status> result){
				if(!current()) return;
				if(request.isLocalOnly()){
					repository.confirmLocalOnly();
					maxID=null;
					onDataLoaded(List.of(),false);
					return;
				}
				maxID=request.getNextMaxID();
				session.filterStatuses(result,getFilterContext());
				onDataLoaded(result,maxID!=null);
			}
			@Override public void onError(ErrorResponse error){
				if(!current()) return;
				if(error instanceof MastodonErrorResponse response && (response.httpStatus==401 || response.httpStatus==403)){
					maxID=null;
					preloader.setMoreAvailable(false);
					if(pruneNBWRemoteItems()) updateList();
				}
				NBWTimelineFragment.this.onError(error);
			}
		}).exec(accountID);
	}

	@Override protected boolean retainDisplayedNBW(){
		var manager=AccountSessionManager.getInstance();
		var session=manager.tryGetAccount(accountID);
		return session!=null && accountID.equals(manager.getLastActiveAccountID())
				&& session.getNBWForumOptionsRepository().getSnapshot().canDisplayRemote;
	}

	@Override
	protected String getMaxID(){
		return maxID;
	}

	@Override
	protected FilterContext getFilterContext(){
		return FilterContext.PUBLIC;
	}

	@Override
	public Uri getWebUri(Uri.Builder base){
		return base.path("/api/v1/timelines/nbw").build();
	}
}
