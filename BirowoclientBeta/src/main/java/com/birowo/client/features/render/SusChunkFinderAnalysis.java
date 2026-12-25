package com.birowo.client.features.render;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.LongPredicate;

final class SusChunkFinderAnalysis {
	static final int AMETHYST = 0;
	static final int KELP = 1;
	static final int CAVE_VINES = 2;
	static final int VINES = 3;
	static final int BAMBOO = 4;
	static final int COCOA = 5;
	static final int BEE_NESTS = 6;
	static final int GROWTH_KINDS = 7;

	private SusChunkFinderAnalysis() {
	}

	static Map<Long, Integer> spreadScores(Collection<ChunkEvidence> evidence, int radius,
			boolean[] enabledKinds) {
		int spread = Math.max(1, Math.min(16, radius));
		List<Map<Long, Integer>> heat = new ArrayList<>(GROWTH_KINDS);
		List<Set<Long>> vetoes = new ArrayList<>(GROWTH_KINDS);
		for (int kind = 0; kind < GROWTH_KINDS; kind++) {
			heat.add(new HashMap<>());
			vetoes.add(new HashSet<>());
		}

		for (ChunkEvidence scan : evidence) {
			int x = chunkX(scan.chunkKey());
			int z = chunkZ(scan.chunkKey());
			for (int kind = 0; kind < GROWTH_KINDS; kind++) {
				if (!enabledKinds[kind]) {
					continue;
				}
				int amount = scan.growth().amount(kind);
				boolean veto = (scan.ungrownMask() & 1 << kind) != 0;
				if (amount == 0 && !veto) {
					continue;
				}
				Map<Long, Integer> kindHeat = heat.get(kind);
				Set<Long> kindVetoes = vetoes.get(kind);
				for (int dx = -spread; dx <= spread; dx++) {
					for (int dz = -spread; dz <= spread; dz++) {
						long key = chunkKey(x + dx, z + dz);
						if (amount > 0) {
							kindHeat.merge(key, amount, Integer::sum);
						}
						if (veto) {
							kindVetoes.add(key);
						}
					}
				}
			}
		}

		Map<Long, Integer> totals = new HashMap<>();
		for (int kind = 0; kind < GROWTH_KINDS; kind++) {
			Map<Long, Integer> kindHeat = heat.get(kind);
			Set<Long> kindVetoes = vetoes.get(kind);
			kindHeat.forEach((key, amount) -> {
				if (!kindVetoes.contains(key)) {
					totals.merge(key, amount, Integer::sum);
				}
			});
		}
		return totals;
	}

	static Map<Long, Integer> spreadScoresForKind(Collection<ChunkEvidence> evidence, int radius,
			boolean[] enabledKinds, int kind) {
		if (!enabledKinds[kind]) {
			return Map.of();
		}
		int spread = Math.max(1, Math.min(16, radius));
		Map<Long, Integer> heat = new HashMap<>();
		Set<Long> vetoes = new HashSet<>();
		for (ChunkEvidence scan : evidence) {
			int amount = scan.growth().amount(kind);
			boolean veto = (scan.ungrownMask() & 1 << kind) != 0;
			if (amount == 0 && !veto) {
				continue;
			}
			int x = chunkX(scan.chunkKey());
			int z = chunkZ(scan.chunkKey());
			for (int dx = -spread; dx <= spread; dx++) {
				for (int dz = -spread; dz <= spread; dz++) {
					long key = chunkKey(x + dx, z + dz);
					if (amount > 0) {
						heat.merge(key, amount, Integer::sum);
					}
					if (veto) {
						vetoes.add(key);
					}
				}
			}
		}
		heat.keySet().removeAll(vetoes);
		return heat;
	}

	static Set<Long> peakCandidates(Map<Long, Integer> scores, int sensitivity, int radius) {
		return peakCandidates(scores, sensitivity, radius, ignored -> false);
	}

	static Set<Long> peakCandidates(Map<Long, Integer> scores, int sensitivity, int radius,
			LongPredicate belowSensitivityEligible) {
		return peakCandidates(scores, sensitivity, radius, ignored -> true, belowSensitivityEligible);
	}

	static Set<Long> peakCandidates(Map<Long, Integer> scores, int sensitivity, int radius,
			LongPredicate candidateEligible, LongPredicate belowSensitivityEligible) {
		int required = Math.max(1, Math.min(20, sensitivity));
		int reach = Math.max(1, Math.min(16, radius));
		Set<Long> result = new HashSet<>();
		for (Map.Entry<Long, Integer> entry : scores.entrySet()) {
			long key = entry.getKey();
			int value = entry.getValue();
			if (!candidateEligible.test(key)
					|| value < required && !belowSensitivityEligible.test(key)) {
				continue;
			}

			int x = chunkX(key);
			int z = chunkZ(key);
			boolean peak = true;
			for (int dx = -reach; dx <= reach && peak; dx++) {
				for (int dz = -reach; dz <= reach; dz++) {
					long neighbour = chunkKey(x + dx, z + dz);
					if ((dx != 0 || dz != 0) && candidateEligible.test(neighbour)
							&& scores.getOrDefault(neighbour, 0) > value) {
						peak = false;
						break;
					}
				}
			}
			if (peak) {
				result.add(key);
			}
		}
		return Set.copyOf(result);
	}

	static long chunkKey(int x, int z) {
		return (long) x << 32 | z & 0xFFFFFFFFL;
	}

	static int chunkX(long key) {
		return (int) (key >> 32);
	}

	static int chunkZ(long key) {
		return (int) key;
	}

	record GrowthCounts(int amethyst, int kelp, int caveVines, int vines, int bamboo, int cocoa, int beeNests) {
		int amount(int kind) {
			return switch (kind) {
				case AMETHYST -> amethyst;
				case KELP -> kelp;
				case CAVE_VINES -> caveVines;
				case VINES -> vines;
				case BAMBOO -> bamboo;
				case COCOA -> cocoa;
				case BEE_NESTS -> beeNests;
				default -> 0;
			};
		}

		int total() {
			return amethyst + kelp + caveVines + vines + bamboo + cocoa + beeNests;
		}
	}

	record ChunkEvidence(long chunkKey, GrowthCounts growth, int ungrownMask) {
	}
}
