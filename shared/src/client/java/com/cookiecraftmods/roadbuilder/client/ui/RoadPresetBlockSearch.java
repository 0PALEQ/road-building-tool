package com.cookiecraftmods.roadbuilder.client.ui;

import net.minecraft.resources.ResourceLocation;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Function;

final class RoadPresetBlockSearch {
    private RoadPresetBlockSearch() {
    }

    static <T> List<T> rank(
            List<T> options,
            String query,
            Function<T, String> displayName,
            Function<T, ResourceLocation> id
    ) {
        String normalizedQuery = normalize(query);
        if (normalizedQuery.isEmpty()) {
            return options;
        }

        String[] tokens = normalizedQuery.split("\\s+");
        String phrase = String.join(" ", tokens);
        return options.stream()
                .map(option -> new Match<>(option, relevance(phrase, tokens, displayName.apply(option), id.apply(option))))
                .filter(match -> match.relevance() != Relevance.NONE)
                .sorted(Comparator.comparing(Match::relevance))
                .map(Match::option)
                .toList();
    }

    private static Relevance relevance(String phrase, String[] tokens, String displayName, ResourceLocation id) {
        String registryId = id.toString();
        if (registryId.equals(phrase)) {
            return Relevance.EXACT_ID;
        }
        if (id.getPath().equals(phrase)) {
            return Relevance.EXACT_NAME;
        }
        if (phrase.indexOf(':') >= 0 && registryId.startsWith(phrase)) {
            return Relevance.PHRASE_START;
        }

        String name = normalize(displayName);
        String path = id.getPath().replace('_', ' ');
        String words = phrase.replace('_', ' ');
        Relevance nameMatch = phraseMatch(name, words);
        Relevance pathMatch = phraseMatch(path, words);
        Relevance best = nameMatch.compareTo(pathMatch) <= 0 ? nameMatch : pathMatch;
        if (best != Relevance.NONE) {
            return best;
        }

        String searchable = name + " " + registryId + " " + path;
        for (String token : tokens) {
            if (!searchable.contains(token)) {
                return Relevance.NONE;
            }
        }
        return Relevance.TOKENS;
    }

    private static Relevance phraseMatch(String text, String phrase) {
        if (phrase.isBlank()) {
            return Relevance.NONE;
        }
        if (text.equals(phrase)) {
            return Relevance.EXACT_NAME;
        }
        if (text.startsWith(phrase + " ")) {
            return Relevance.PHRASE_START;
        }
        if ((" " + text + " ").contains(" " + phrase + " ")) {
            return Relevance.WHOLE_PHRASE;
        }
        if (text.startsWith(phrase)) {
            return Relevance.PREFIX;
        }
        if (text.contains(" " + phrase)) {
            return Relevance.WORD_PREFIX;
        }
        return text.contains(phrase) ? Relevance.SUBSTRING : Relevance.NONE;
    }

    static int preferredIndex(
            List<ResourceLocation> optionIds,
            ResourceLocation preferredId,
            boolean preferredIdIsAvailable,
            boolean selectBestMatch
    ) {
        Objects.requireNonNull(optionIds, "optionIds");
        Objects.requireNonNull(preferredId, "preferredId");
        if (selectBestMatch && preferredIdIsAvailable && !optionIds.isEmpty()) {
            return 0;
        }
        int exactMatch = optionIds.indexOf(preferredId);
        if (exactMatch >= 0) {
            return exactMatch;
        }
        return preferredIdIsAvailable && !optionIds.isEmpty() ? 0 : -1;
    }

    private static String normalize(String value) {
        return value.strip().toLowerCase(Locale.ROOT);
    }

    private enum Relevance {
        EXACT_ID, EXACT_NAME, PHRASE_START, WHOLE_PHRASE, PREFIX, WORD_PREFIX, SUBSTRING, TOKENS, NONE
    }

    private record Match<T>(T option, Relevance relevance) {
    }
}
