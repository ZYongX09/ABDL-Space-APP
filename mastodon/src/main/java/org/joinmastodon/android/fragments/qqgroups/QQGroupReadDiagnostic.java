package org.joinmastodon.android.fragments.qqgroups;

import android.os.SystemClock;
import android.util.Log;

import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;

final class QQGroupReadDiagnostic{
	static final String TAG="QQGroupReadDiag";
	private static final AtomicInteger NEXT_ID=new AtomicInteger();

	enum Phase{
		INVITE_REQUESTED, INVITE_RECEIVED, INVITE_FAILED, INVITE_CANCELED,
		WEBVIEW_STARTED, WEBVIEW_INIT_FAILED, NAVIGATION_STARTED, MAIN_FRAME_STARTED, SHORT_REDIRECT_ACCEPTED,
		NAVIGATION_REJECTED, DOCUMENT_COMMITTED, DOWNLOAD_BLOCKED,
		QQ_APP_BLOCKED, RELOAD_BLOCKED, MAIN_FRAME_REPEATED, MAIN_FRAME_REJECTED, DOCUMENT_REPLACED,
		ANCHOR_CHANGED, QUERY_EQUIVALENT, HISTORY_CLEANED, HISTORY_UNCONFIRMED, INVITE_CHANGED,
		VIEW_DETACHED, LOCATION_PENDING, SAMPLING_RESUMED, DOCUMENT_ERROR, HISTORY_UNSUPPORTED,
		HISTORY_CONFIRMED, SCRIPT_LOCATION_CHANGED, RECOMMIT_WAITING, RECOMMITTED, LOCATION_REJECTED,
		SHARE_RESTORED, EXTERNAL_REJECTED, HISTORY_PAGE_CHANGED, LOCATION_TIMEOUT, HISTORY_PENDING,
		PAGE_HTTP_ERROR, PAGE_NETWORK_ERROR, PAGE_TLS_ERROR, PAGE_AUTH_REQUIRED, PAGE_CERT_REQUIRED, RENDERER_GONE,
		DOM_SAMPLING, DOM_WAITING, DOM_READY, DOM_REJECTED, DOM_BLOCKED, DOM_LOST, JS_EVALUATION_FAILED,
		INVALID_SCRIPT_RESULT, GROUP_MISMATCH, NATIVE_IDENTITY_REJECTED, DESTINATION_REJECTED, JOIN_URI_REJECTED,
		DOCUMENT_FINISHED, READ_DEADLINE, SNAPSHOT_SETTLED, SCREEN_STOPPED, SCREEN_CLOSED,
		INVITE_INVALID, OBSERVATION_REQUESTED, OBSERVATION_RECORDED, OBSERVATION_SUPERSEDED, OBSERVATION_CONFLICT, OBSERVATION_FAILED
	}

	enum DomReason{
		DOCUMENT_MISMATCH, BODY_MISSING, VIEWPORT_MISSING, GROUP_FRAME_MISSING, GROUP_FRAME_AMBIGUOUS,
		GROUP_CARD_MISSING, GROUP_CARD_AMBIGUOUS, GROUP_CARD_PENDING, IDENTITY_AMBIGUOUS, IDENTITY_MISSING, NAME_MISSING, NUMBER_MISSING,
		IDENTITY_SCOPE, NAME_PENDING, NUMBER_PENDING, NAME_FORMAT, NUMBER_FORMAT, ATTRIBUTE_LIMIT, TEXT_LIMIT, DEPTH_LIMIT, NODE_LIMIT,
		VERIFICATION_CONTROL, PAGE_ERROR_NOTICE, PAGE_STOP_NOTICE, UNEXPECTED, UNKNOWN;

		static DomReason fromPage(String code){
			if(code!=null) for(DomReason reason:values()) if(reason.label().equals(code)) return reason;
			return UNKNOWN;
		}

		String label(){ return name().toLowerCase(Locale.ROOT); }
	}

	private final int attempt=NEXT_ID.incrementAndGet();
	private final long start=SystemClock.uptimeMillis();

	static boolean enabled(){ return Log.isLoggable(TAG,Log.DEBUG); }

	void event(Phase phase){ emit(phase,""); }

	void dom(Phase phase,DomReason reason){ emit(phase," reason="+reason.label()); }

	void http(Phase phase,int status){
		emit(phase," http="+(status>=100 && status<=599 ? status : 0));
	}

	void networkError(int code){
		emit(Phase.PAGE_NETWORK_ERROR," code="+(code>=-64 && code<0 ? code : 0));
	}

	// Only enum values and bounded system codes are emitted; no URL, page text, or exception enters this logger.
	private void emit(Phase phase,String details){
		if(enabled()) Log.d(TAG,"read="+attempt+" elapsed_ms="+(SystemClock.uptimeMillis()-start)+" phase="+phase.name().toLowerCase(Locale.ROOT)+details);
	}
}
