package com.novaris.lifesimulator.service.agent;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import tools.jackson.databind.JsonNode;

/**
 * Finds the numbers in free text (English and Arabic digits, suffixes, and number words). Two guards depend on it:
 * a value the Agent wants to save must appear in the user's own words, and an explanation may only contain numbers
 * that appear in the verified results.
 */
final class NumberText {

	private static final Pattern TOKEN = Pattern.compile(
			"(?<![\\w.])(\\d{1,3}(?:,\\d{3})+|\\d+)(\\.\\d+)?\\s*(k\\b|thousand\\b|million\\b|ألف|الف|آلاف|الاف|مليون)?",
			Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
	private static final Pattern WORDS = Pattern.compile(
			"\\b(zero|one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve|thirteen|fourteen|fifteen|sixteen|seventeen|eighteen|nineteen|twenty|thirty|forty|fifty|sixty|seventy|eighty|ninety|hundred|half)\\b"
			+ "|(?<![\\p{L}])(صفر|زيرو|واحد|واحدة|اثنين|اتنين|إثنين|ثلاثة|تلاتة|ثلاثه|تلاته|أربعة|اربعة|اربعه|خمسة|خمسه|ستة|سته|سبعة|سبعه|ثمانية|تمانية|ثمانيه|تسعة|تسعه|عشرة|عشره|عشرين|ثلاثين|تلاتين|أربعين|اربعين|خمسين|ستين|سبعين|ثمانين|تمانين|تسعين|مائة|مية|ميه|ألفين|الفين|ألف|الف|مليون|نصف|نص)(?![\\p{L}])",
			Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
	private static final Pattern DIGIT_RUN = Pattern.compile("\\d+(?:\\.\\d+)?");
	private static final Map<String, Integer> WORD_VALUES = Map.ofEntries(
			Map.entry("zero", 0), Map.entry("one", 1), Map.entry("two", 2), Map.entry("three", 3), Map.entry("four", 4),
			Map.entry("five", 5), Map.entry("six", 6), Map.entry("seven", 7), Map.entry("eight", 8), Map.entry("nine", 9),
			Map.entry("ten", 10), Map.entry("eleven", 11), Map.entry("twelve", 12), Map.entry("thirteen", 13),
			Map.entry("fourteen", 14), Map.entry("fifteen", 15), Map.entry("sixteen", 16), Map.entry("seventeen", 17),
			Map.entry("eighteen", 18), Map.entry("nineteen", 19), Map.entry("twenty", 20), Map.entry("thirty", 30),
			Map.entry("forty", 40), Map.entry("fifty", 50), Map.entry("sixty", 60), Map.entry("seventy", 70),
			Map.entry("eighty", 80), Map.entry("ninety", 90), Map.entry("hundred", 100),
			Map.entry("صفر", 0), Map.entry("زيرو", 0), Map.entry("واحد", 1), Map.entry("واحدة", 1),
			Map.entry("اثنين", 2), Map.entry("اتنين", 2), Map.entry("إثنين", 2),
			Map.entry("ثلاثة", 3), Map.entry("تلاتة", 3), Map.entry("ثلاثه", 3), Map.entry("تلاته", 3),
			Map.entry("أربعة", 4), Map.entry("اربعة", 4), Map.entry("اربعه", 4),
			Map.entry("خمسة", 5), Map.entry("خمسه", 5), Map.entry("ستة", 6), Map.entry("سته", 6),
			Map.entry("سبعة", 7), Map.entry("سبعه", 7), Map.entry("ثمانية", 8), Map.entry("تمانية", 8), Map.entry("ثمانيه", 8),
			Map.entry("تسعة", 9), Map.entry("تسعه", 9), Map.entry("عشرة", 10), Map.entry("عشره", 10),
			Map.entry("عشرين", 20), Map.entry("ثلاثين", 30), Map.entry("تلاتين", 30),
			Map.entry("أربعين", 40), Map.entry("اربعين", 40), Map.entry("خمسين", 50),
			Map.entry("ستين", 60), Map.entry("سبعين", 70), Map.entry("ثمانين", 80), Map.entry("تمانين", 80),
			Map.entry("تسعين", 90), Map.entry("مائة", 100), Map.entry("مية", 100), Map.entry("ميه", 100),
			Map.entry("ألف", 1000), Map.entry("الف", 1000), Map.entry("ألفين", 2000), Map.entry("الفين", 2000),
			Map.entry("مليون", 1_000_000));

	private NumberText() {
	}

	/** Normalizes Eastern Arabic / Persian digits (٠-٩ / ۰-۹) and Arabic decimal/thousands marks into ASCII. */
	static String normalizeDigits(String input) {
		if (input == null || input.isEmpty()) {
			return "";
		}
		StringBuilder sb = new StringBuilder(input.length());
		for (int i = 0; i < input.length(); i++) {
			char c = input.charAt(i);
			if (c >= '\u0660' && c <= '\u0669') {
				sb.append((char) ('0' + (c - '\u0660')));
			}
			else if (c >= '\u06F0' && c <= '\u06F9') {
				sb.append((char) ('0' + (c - '\u06F0')));
			}
			else if (c == '\u066B') {
				sb.append('.');
			}
			else if (c == '\u066C') {
				sb.append(',');
			}
			else {
				sb.append(c);
			}
		}
		return sb.toString();
	}

	static BigDecimal normalize(BigDecimal value) {
		BigDecimal stripped = value.stripTrailingZeros();
		return stripped.scale() < 0 ? stripped.setScale(0) : stripped;
	}

	/** Numeric values in {@code text}: digits (with thousands separators and k/thousand/million suffixes) and, optionally, number words. */
	static Set<BigDecimal> numbers(String text, boolean includeWords) {
		Set<BigDecimal> out = new HashSet<>();
		if (text == null) {
			return out;
		}
		String normalized = normalizeDigits(text);
		Matcher m = TOKEN.matcher(normalized);
		while (m.find()) {
			BigDecimal value = new BigDecimal(m.group(1).replace(",", "") + (m.group(2) == null ? "" : m.group(2)));
			out.add(normalize(value));
			String suffix = m.group(3) == null ? "" : m.group(3).toLowerCase(Locale.ROOT);
			if (suffix.equals("k") || suffix.equals("thousand") || suffix.equals("ألف") || suffix.equals("الف")
					|| suffix.equals("آلاف") || suffix.equals("الاف")) {
				out.add(normalize(value.multiply(BigDecimal.valueOf(1000))));
			}
			else if (suffix.equals("million") || suffix.equals("مليون")) {
				out.add(normalize(value.multiply(BigDecimal.valueOf(1_000_000))));
			}
		}
		if (includeWords) {
			Matcher w = WORDS.matcher(normalized);
			while (w.find()) {
				String raw = w.group(1) != null ? w.group(1) : w.group(2);
				if (raw == null) {
					continue;
				}
				String word = raw.toLowerCase(Locale.ROOT);
				if (word.equals("half") || word.equals("نصف") || word.equals("نص")) {
					out.add(new BigDecimal("0.5"));
				}
				else if (WORD_VALUES.containsKey(word)) {
					out.add(BigDecimal.valueOf(WORD_VALUES.get(word)));
				}
			}
		}
		return out;
	}

	/** The numbers written in a text, in order, each as the value the writer meant (a "k" suffix is expanded). */
	static List<BigDecimal> tokens(String text) {
		List<BigDecimal> out = new ArrayList<>();
		if (text == null) {
			return out;
		}
		String normalized = normalizeDigits(text);
		Matcher m = TOKEN.matcher(normalized);
		while (m.find()) {
			BigDecimal value = new BigDecimal(m.group(1).replace(",", "") + (m.group(2) == null ? "" : m.group(2)));
			String suffix = m.group(3) == null ? "" : m.group(3).toLowerCase(Locale.ROOT);
			if (suffix.equals("k") || suffix.equals("thousand") || suffix.equals("ألف") || suffix.equals("الف")
					|| suffix.equals("آلاف") || suffix.equals("الاف")) {
				value = value.multiply(BigDecimal.valueOf(1000));
			}
			else if (suffix.equals("million") || suffix.equals("مليون")) {
				value = value.multiply(BigDecimal.valueOf(1_000_000));
			}
			out.add(normalize(value));
		}
		return out;
	}

	/** Every numeric node of a JSON tree and every digit run inside its strings (dates, names that contain numbers). */
	static Set<BigDecimal> numbersIn(JsonNode tree) {
		Set<BigDecimal> out = new HashSet<>();
		collect(tree, out);
		return out;
	}

	private static void collect(JsonNode node, Set<BigDecimal> out) {
		if (node == null || node.isNull()) {
			return;
		}
		if (node.isNumber()) {
			BigDecimal v = node.decimalValue();
			out.add(normalize(v));
			out.add(normalize(v.abs()));
			out.add(normalize(v.abs().multiply(BigDecimal.valueOf(100))));
		}
		else if (node.isString()) {
			Matcher m = DIGIT_RUN.matcher(normalizeDigits(node.asString()));
			while (m.find()) {
				out.add(normalize(new BigDecimal(m.group())));
			}
		}
		else if (node.isObject() || node.isArray()) {
			node.forEach(child -> collect(child, out));
		}
	}

	static boolean contains(Set<BigDecimal> set, BigDecimal value) {
		return set.contains(normalize(value));
	}
}
