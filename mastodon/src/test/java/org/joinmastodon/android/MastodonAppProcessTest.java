package org.joinmastodon.android;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.ActivityManager;
import android.content.Context;
import android.os.Process;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.List;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.shadows.ShadowActivityManager;

@RunWith(RobolectricTestRunner.class)
@Config(sdk={26,27,28}, application=CompatibilityTestApplication.class)
public class MastodonAppProcessTest{
	@Rule public TemporaryFolder temp=new TemporaryFolder();

	@Test @Config(sdk={26,27})
	public void missingProcessListUsesOnlyFirstCmdlineField() throws IOException{
		Context context=RuntimeEnvironment.getApplication();
		setProcesses(context,List.of());
		assertNull(context.getSystemService(ActivityManager.class).getRunningAppProcesses());
		var cmdline=temp.newFile().toPath();
		Files.writeString(cmdline,context.getPackageName()+"\0ignored");
		String name=MastodonApp.getCurrentProcessName(context,cmdline.toFile());
		assertEquals(context.getPackageName(),name);
		assertTrue(MastodonApp.isMainProcess(context.getPackageName(),name));
	}

	@Test @Config(sdk={26,27})
	public void requiresOwnPidAndNeverPromotesRemoteOrUnknownProcess() throws IOException{
		Context context=RuntimeEnvironment.getApplication();
		String pkg=context.getPackageName();
		int pid=Process.myPid();
		var other=new ActivityManager.RunningAppProcessInfo(pkg,pid+1,new String[]{pkg});
		var own=new ActivityManager.RunningAppProcessInfo(pkg+":pushcore",pid,new String[]{pkg});
		var cmdline=temp.newFile().toPath();
		Files.writeString(cmdline,pkg+"\0");
		setProcesses(context,List.of(other,own));
		assertEquals(pkg+":pushcore",MastodonApp.getCurrentProcessName(context,cmdline.toFile()));

		setProcesses(context,List.of(other));
		Files.writeString(cmdline,pkg+":pushcore\0"+pkg+"\0");
		String name=MastodonApp.getCurrentProcessName(context,cmdline.toFile());
		assertEquals(pkg+":pushcore",name);
		assertFalse(MastodonApp.isMainProcess(pkg,name));

		Files.writeString(cmdline,pkg); // A truncated field must not be treated as a match.
		assertNull(MastodonApp.getCurrentProcessName(context,cmdline.toFile()));
		Files.delete(cmdline);
		name=MastodonApp.getCurrentProcessName(context,cmdline.toFile());
		assertNull(name);
		assertFalse(MastodonApp.isMainProcess(pkg,name));
	}

	private static void setProcesses(Context context,List<ActivityManager.RunningAppProcessInfo> processes){
		ShadowActivityManager manager=Shadow.extract(context.getSystemService(ActivityManager.class));
		manager.setProcesses(processes);
	}

	@Test
	public void onlyMainProcessSchedulesPendingTransfers(){
		assertTrue(MastodonApp.isMainProcess("top.abdl_space.app", "top.abdl_space.app"));
		assertFalse(MastodonApp.isMainProcess("top.abdl_space.app", "top.abdl_space.app:pushcore"));
		assertFalse(MastodonApp.isMainProcess("top.abdl_space.app", null));
	}

	@Test
	public void mainProcessRestoresPersistentNovelCleanupMarkers(){
		String source=new File("src/main/java/org/joinmastodon/android/MastodonApp.java").toPath().toFile().exists()
				? readSource("src/main/java/org/joinmastodon/android/MastodonApp.java") : "";
		assertTrue(source.contains("NovelAccountCleanupWorker.enqueuePending(context)"));
	}

	private static String readSource(String path){
		try{
			return java.nio.file.Files.readString(new File(path).toPath());
		}catch(java.io.IOException e){
			throw new AssertionError(e);
		}
	}
}
