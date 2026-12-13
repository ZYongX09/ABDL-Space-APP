package org.joinmastodon.android.api.session;

import org.joinmastodon.android.model.Token;

import java.util.Objects;

import androidx.annotation.Nullable;

/** Pins NBW display or request work to one selected account and its original credential. */
public final class NBWPresentationOwner{
	public final AccountSession session;
	public final NBWForumOptionsRepository repository;
	private final String accountID, credential;
	private final Token token;
	private final ContentAccessCoordinator.Owner contentOwner;
	private final boolean protectedContent;

	public NBWPresentationOwner(AccountSession session){
		this.session=session;
		accountID=session.getID();
		token=session.token;
		credential=token==null ? null : token.accessToken;
		repository=session.getNBWForumOptionsRepository();
		protectedContent=ContentAccessCoordinator.applies(session);
		contentOwner=protectedContent ? session.getContentAccessCoordinator().capture() : null;
	}

	public boolean isCurrentAccount(){
		var manager=AccountSessionManager.getInstance();
		return accountID.equals(manager.getLastActiveAccountID()) && manager.tryGetAccount(accountID)==session
				&& session.token==token && Objects.equals(credential,token==null ? null : token.accessToken);
	}

	public boolean allowsContent(){
		return isCurrentAccount() && (!protectedContent || contentOwner!=null && contentOwner.canFetchMedia());
	}

	@Nullable public NBWForumOptionsRepository.Snapshot snapshot(){
		return allowsContent() ? repository.getSnapshot() : null;
	}

	/** Captured bearer for a request already fenced to this owner; never substitute a live token. */
	@Nullable public String authorizationToken(){ return credential; }

	/** NBW request work always needs the selected session; background reads cannot borrow another grant. */
	public boolean canRead(){ return readTicket()>=0; }

	/** The caller must have committed the payload to this view under the supplied generation. */
	public boolean canRetain(long generation){
		var state=snapshot();
		return state!=null && state.generation==generation && state.canDisplayRemote;
	}

	public long readTicket(){
		var state=snapshot();
		return state!=null && state.canRead() ? state.readEpoch : -1;
	}

	public boolean acceptsRead(long ticket){ return ticket>=0 && ticket==readTicket(); }
}
