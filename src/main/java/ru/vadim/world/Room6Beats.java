package ru.vadim.world;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.Set;

/**
 * Каталог из 9 лучших баттл-битов из FreestyleBattle с нарастанием BPM на все 5 раундов (без повторов!):
 * - Раунды 1–2 (Tier 1, ~100–105 BPM): раскачка (Scratch & Spank, Jittery Funk Break, Balalaika Hustle)
 * - Раунд 3 (Tier 2, ~113–123 BPM): накал (Gritty Brass Beat, Cellule Noire, Purple Glitch)
 * - Раунды 4–5 (Tier 3, ~126–136 BPM): финал-босс (Bandit's Feast, Boss Mode, Skippy Club Beat)
 */
public final class Room6Beats {
	public record Beat(String id, String title, double bpm, double firstBeat, int bars, int tier) {
		/** Длительность одной доли в секундах. */
		public double beatLength() { return 60.0 / bpm; }

		/** Переводит время трека (сек) в непрерывный номер доли (0.0, 1.0, 2.0...). */
		public double beatAt(double sec) { return (sec - firstBeat) / beatLength(); }

		/** Переводит номер доли во время трека (сек). */
		public double beatTime(double beat) { return firstBeat + beat * beatLength(); }

		/** Сколько серверных тиков (20 TPS) длится указанное число долей. */
		public int ticksForBeats(int beats) {
			return Math.max(1, (int) Math.round(beats * beatLength() * 20.0));
		}

		public String label() {
			return title + " · " + Math.round(bpm) + " BPM";
		}
	}

	public static final List<Beat> ALL = List.of(
			// Раунд 1 (Tier 1: ~100–105 BPM)
			new Beat("18", "Scratch & Spank", 99.885, 0.0207, 24, 1),
			new Beat("19", "Jittery Funk Break", 100.848, 0.0210, 24, 1),
			new Beat("20", "Balalaika Hustle", 104.548, 0.0206, 24, 1),
			// Раунд 2 (Tier 2: ~113–123 BPM)
			new Beat("25", "Gritty Brass Beat", 113.050, 0.0206, 24, 2),
			new Beat("29", "Cellule Noire", 117.098, 0.0192, 24, 2),
			new Beat("31", "Purple Glitch", 122.580, 0.0204, 24, 2),
			// Раунд 3 (Tier 3: ~126–136 BPM)
			new Beat("33", "Bandit's Feast", 126.072, 0.0220, 24, 3),
			new Beat("36", "Boss Mode", 132.202, 0.0209, 24, 3),
			new Beat("38", "Skippy Club Beat", 135.351, 0.0198, 24, 3)
	);

	public static final Beat DEFAULT = ALL.get(0);

	private Room6Beats() {}

	public static Beat byId(String id) {
		if (id == null || id.isEmpty()) return DEFAULT;
		for (Beat b : ALL) {
			if (b.id().equals(id)) return b;
		}
		return DEFAULT;
	}

	/** Подбирает случайный бит нужного тира (1..3) на 5 раундов без повторов внутри матча. */
	public static Beat pickForRound(int roundNum, Set<String> usedIds, Random rng) {
		int tier = switch (roundNum) {
			case 1, 2 -> 1;
			case 3 -> 2;
			default -> 3;
		};
		List<Beat> pool = new ArrayList<>();
		for (Beat b : ALL) {
			if (b.tier() == tier && (usedIds == null || !usedIds.contains(b.id()))) {
				pool.add(b);
			}
		}
		if (pool.isEmpty()) {
			for (Beat b : ALL) {
				if (usedIds == null || !usedIds.contains(b.id())) pool.add(b);
			}
		}
		if (pool.isEmpty()) pool = new ArrayList<>(ALL);
		Beat chosen = pool.get(rng.nextInt(pool.size()));
		if (usedIds != null) usedIds.add(chosen.id());
		return chosen;
	}
}
