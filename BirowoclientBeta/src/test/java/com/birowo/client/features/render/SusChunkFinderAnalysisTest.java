package com.birowo.client.features.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

class SusChunkFinderAnalysisTest {
	@Test
	void classicGrowthCountsIncludeCocoaAndBeeNests() {
		var growth = new SusChunkFinderAnalysis.GrowthCounts(2, 3, 5, 7, 11, 13, 17);

		assertEquals(58, growth.total());
		assertEquals(13, growth.amount(SusChunkFinderAnalysis.COCOA));
		assertEquals(17, growth.amount(SusChunkFinderAnalysis.BEE_NESTS));
	}

	@Test
	void classicSpreadUsesAnUngrownSignalAsATypeSpecificVeto() {
		var scans = List.of(
				new SusChunkFinderAnalysis.ChunkEvidence(
						SusChunkFinderAnalysis.chunkKey(0, 0),
						new SusChunkFinderAnalysis.GrowthCounts(2, 0, 0, 0, 0, 0, 0), 0),
				new SusChunkFinderAnalysis.ChunkEvidence(
						SusChunkFinderAnalysis.chunkKey(1, 0),
						new SusChunkFinderAnalysis.GrowthCounts(0, 0, 0, 0, 0, 3, 0),
						1 << SusChunkFinderAnalysis.COCOA));
		boolean[] enabled = { true, false, false, false, false, true, false };

		Map<Long, Integer> scores = SusChunkFinderAnalysis.spreadScores(scans, 1, enabled);

		assertEquals(2, scores.get(SusChunkFinderAnalysis.chunkKey(0, 0)));
		assertEquals(2, scores.get(SusChunkFinderAnalysis.chunkKey(1, 0)));
		assertFalse(scores.containsKey(SusChunkFinderAnalysis.chunkKey(2, 0)));
		assertEquals(2, scores.get(SusChunkFinderAnalysis.chunkKey(1, 1)));
	}

	@Test
	void sensitivityAndLocalPeaksFilterSpreadScores() {
		Map<Long, Integer> scores = Map.of(
				SusChunkFinderAnalysis.chunkKey(-2, 3), 3,
				SusChunkFinderAnalysis.chunkKey(-1, 3), 8,
				SusChunkFinderAnalysis.chunkKey(4, 3), 5);

		Set<Long> candidates = SusChunkFinderAnalysis.peakCandidates(scores, 5, 1);

		assertEquals(Set.of(SusChunkFinderAnalysis.chunkKey(-1, 3),
				SusChunkFinderAnalysis.chunkKey(4, 3)), candidates);
		assertFalse(candidates.contains(SusChunkFinderAnalysis.chunkKey(-2, 3)));
		assertTrue(candidates.contains(SusChunkFinderAnalysis.chunkKey(4, 3)));
	}

	@Test
	void emptyChunkAmethystEvidenceCanPassBelowSensitivity() {
		Map<Long, Integer> scores = Map.of(
				SusChunkFinderAnalysis.chunkKey(0, 0), 1,
				SusChunkFinderAnalysis.chunkKey(5, 5), 3);

		Set<Long> candidates = SusChunkFinderAnalysis.peakCandidates(
				scores, 6, 1, key -> key == SusChunkFinderAnalysis.chunkKey(0, 0));

		assertEquals(Set.of(SusChunkFinderAnalysis.chunkKey(0, 0)), candidates);
	}

	@Test
	void ineligibleHighScoreDoesNotSuppressAnEligiblePeak() {
		long eligible = SusChunkFinderAnalysis.chunkKey(0, 0);
		long outOfRange = SusChunkFinderAnalysis.chunkKey(1, 0);
		Map<Long, Integer> scores = Map.of(eligible, 6, outOfRange, 10);

		Set<Long> candidates = SusChunkFinderAnalysis.peakCandidates(
				scores, 5, 1, key -> key == eligible, ignored -> false);

		assertEquals(Set.of(eligible), candidates);
	}

	@Test
	void amethystHeatSpreadsOnlyAmethystAndHonoursItsVeto() {
		var scans = List.of(
				new SusChunkFinderAnalysis.ChunkEvidence(
						SusChunkFinderAnalysis.chunkKey(0, 0),
						new SusChunkFinderAnalysis.GrowthCounts(2, 0, 0, 0, 0, 0, 0), 0),
				new SusChunkFinderAnalysis.ChunkEvidence(
						SusChunkFinderAnalysis.chunkKey(1, 0),
						new SusChunkFinderAnalysis.GrowthCounts(0, 0, 0, 0, 0, 0, 0),
						1 << SusChunkFinderAnalysis.AMETHYST));

		Map<Long, Integer> scores = SusChunkFinderAnalysis.spreadScoresForKind(
				scans, 1, new boolean[] { true, false, false, false, false, false, false },
				SusChunkFinderAnalysis.AMETHYST);

		assertFalse(scores.containsKey(SusChunkFinderAnalysis.chunkKey(0, 0)));
		assertFalse(scores.containsKey(SusChunkFinderAnalysis.chunkKey(1, 0)));
		assertEquals(2, scores.get(SusChunkFinderAnalysis.chunkKey(-1, 0)));
	}

	@Test
	void chunkCoordinatesRoundTripAtNegativePositions() {
		long key = SusChunkFinderAnalysis.chunkKey(-12, -31);

		assertEquals(-12, SusChunkFinderAnalysis.chunkX(key));
		assertEquals(-31, SusChunkFinderAnalysis.chunkZ(key));
	}
}
