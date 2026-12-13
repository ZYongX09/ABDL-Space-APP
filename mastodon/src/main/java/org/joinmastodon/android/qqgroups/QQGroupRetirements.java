package org.joinmastodon.android.qqgroups;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.function.Consumer;

/** UI-thread cache of terminal states already confirmed by this site's API. */
public final class QQGroupRetirements{
	private static final int MAX_ENTRIES=512;
	private static final LinkedHashSet<String> removed=new LinkedHashSet<>();
	private static final Set<Consumer<String>> observers=new LinkedHashSet<>();

	private QQGroupRetirements(){}

	public static boolean isRemoved(String id){ return id!=null && removed.contains(id); }

	public static Runnable observe(Consumer<String> observer){
		observers.add(observer);
		return ()->observers.remove(observer);
	}

	public static void record(String id){
		if(id==null || !removed.add(id)) return;
		if(removed.size()>MAX_ENTRIES){
			var oldest=removed.iterator();
			oldest.next();
			oldest.remove();
		}
		for(Consumer<String> observer:Set.copyOf(observers)) observer.accept(id);
	}
}
