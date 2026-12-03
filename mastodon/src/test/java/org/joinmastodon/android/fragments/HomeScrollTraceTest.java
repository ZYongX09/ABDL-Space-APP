package org.joinmastodon.android.fragments;

import org.junit.Test;

import static org.junit.Assert.*;

public class HomeScrollTraceTest{
	@Test public void severeGapUsesRefreshIntervalNotAFixedSixtyHertzThreshold(){
		long sixty=16_666_667, oneTwenty=8_333_333;
		assertFalse(HomeScrollTrace.isSevere(2*sixty,sixty));
		assertFalse(HomeScrollTrace.isSevere(4*sixty+1_000_000,sixty));
		assertTrue(HomeScrollTrace.isSevere(5*sixty,sixty));
		assertTrue(HomeScrollTrace.isSevere(5*oneTwenty,oneTwenty));
		assertFalse(HomeScrollTrace.isSevere(5*oneTwenty,sixty));
	}
}
