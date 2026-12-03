package org.joinmastodon.android.startup;

import android.os.Build;
import android.os.Process;
import android.os.SystemClock;
import android.os.Trace;

/** One launcher startup. Emits timing only to a local system trace; no account or content data. */
public final class HomeStartupMetrics{
	public enum Phase{
		SHELL("ABDL.home.shell"), CACHE_READ("ABDL.home.cache_read"), NETWORK_LOAD("ABDL.home.network_load"),
		CACHE_FRAME("ABDL.home.cache_frame"), NETWORK_FRAME("ABDL.home.network_frame"),
		EMPTY_FRAME("ABDL.home.empty_frame"), ERROR_FRAME("ABDL.home.error_frame"), OTHER_FRAME("ABDL.launch.destination");
		final String traceName;
		Phase(String name){ traceName=name; }
	}

	private final long start;
	private final long[] timestamps=new long[Phase.values().length];
	private boolean reported;

	public HomeStartupMetrics(){
		long processStart=Process.getStartUptimeMillis();
		long now=SystemClock.uptimeMillis();
		start=processStart>0 && now>=processStart && now-processStart<10_000 ? processStart : now;
	}

	public void mark(Phase phase){
		int index=phase.ordinal();
		if(timestamps[index]!=0) return;
		long now=SystemClock.uptimeMillis();
		timestamps[index]=now;
		Trace.beginSection(phase.traceName);
		Trace.endSection();
		if(Build.VERSION.SDK_INT>=29) Api29.counter(phase.traceName+"_ms",now-start);
	}

	public boolean hasMarked(Phase phase){ return timestamps[phase.ordinal()]!=0; }
	public boolean isReported(){ return reported; }

	public boolean acceptUsableFrame(Phase phase){
		mark(phase);
		if(reported) return false;
		reported=true;
		return true;
	}

	@androidx.annotation.RequiresApi(29)
	private static final class Api29{
		@androidx.annotation.DoNotInline static void counter(String name,long ms){ Trace.setCounter(name,ms); }
	}
}
