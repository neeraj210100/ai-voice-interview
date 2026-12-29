package com.example.interviewer.service;

import com.example.interviewer.model.Models.*;
import com.fasterxml.jackson.databind.JsonNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.*;

/**
 * Fetches currently trending / recently asked interview questions for the candidate's tech stack
 * from the web (via the selected provider's search grounding) at the start of every interview session.
 */
@Service
public class QuestionResearchService {

    private static final Logger log = LoggerFactory.getLogger(QuestionResearchService.class);

    public record Result(List<ResearchItem> items, List<Source> sources) {}

    private final AiProviderRouter ai;

    public QuestionResearchService(AiProviderRouter ai) { this.ai = ai; }

    public Result fetch(Session s) throws Exception {
        if (s.techStack.isEmpty()) return new Result(List.of(), List.of());
        int year = LocalDate.now().getYear();
        String stack = String.join(", ", s.techStack.subList(0, Math.min(6, s.techStack.size())));

        String system = """
                You are a research assistant who collects CURRENT, real-world interview questions from the web for a mock interview.
                Always use the web search tool. Prefer recent sources (last ~12-18 months): engineering blogs, Baeldung, GeeksforGeeks,
                InterviewBit, DigitalOcean, dev.to, Medium, Glassdoor / AmbitionBox / LeetCode Discuss interview experiences, Reddit
                interview-experience threads, and official documentation. Never invent a URL.""";
        String user = """
                Candidate: role "%s", experience "%s", difficulty "%s".
                Main technologies on the resume: %s.

                Run several searches (about one or two per major technology, plus one for the role overall), for example
                "<technology> interview questions %d", "<role> interview experience %d recently asked".
                Collect interview questions that are trending or recently asked for these technologies at this experience level.

                Rules:
                - Prefer practical, scenario-style and "why/trade-off" questions over trivia definitions.
                - Paraphrase every question in your own words. Do not copy passages or answers from the pages.
                - sourceUrl and sourceTitle must come from a page your searches actually returned.
                - Cover every listed technology; 12-18 items in total.

                Return ONLY this JSON:
                {"items":[{"skill": string (one of the listed technologies), "question": string,
                           "whyTrending": string (max 20 words), "sourceTitle": string, "sourceUrl": string}]}
                """.formatted(s.role, s.experienceLevel, s.difficulty, stack, year, year);

        AiProviderClient.SearchResult res = ai.completeWithSearch(system, user, 8000, 8);

        Set<String> real = new HashSet<>();
        Map<String, Source> byTitle = new HashMap<>();
        for (Source src : res.sources()) {
            if (src.url() == null || !src.url().startsWith("http")) continue;
            real.add(norm(src.url()));
            if (src.title() != null && !src.title().isBlank()) byTitle.putIfAbsent(normTitle(src.title()), src);
        }

        JsonNode root = ai.extractJson(res.text());
        List<ResearchItem> items = new ArrayList<>();
        Map<String, Source> used = new LinkedHashMap<>();
        for (JsonNode n : root.path("items")) {
            String q = n.path("question").asText("").trim();
            String url = n.path("sourceUrl").asText("").trim();
            String title = n.path("sourceTitle").asText("").trim();
            if (q.isEmpty() || !url.startsWith("http")) continue;
            // keep only questions whose cited page genuinely appeared in the search results
            Source grounded = null;
            if (real.contains(norm(url))) {
                grounded = new Source(title.isBlank() ? url : title, url);
            } else if (!title.isBlank()) {
                // Some providers (e.g. Gemini groundings) don't expose the original page URL directly;
                // fall back to a page from the search results with the exact same title.
                grounded = byTitle.get(normTitle(title));
            }
            if (grounded == null) continue;
            items.add(new ResearchItem(n.path("skill").asText("General"), q, n.path("whyTrending").asText(""),
                    grounded.title(), grounded.url()));
            used.putIfAbsent(norm(grounded.url()), grounded);
        }
        log.info("Research: {} verified questions from {} sources ({} provider sources, stack: {})",
                items.size(), used.size(), res.sources().size(), stack);
        if (items.isEmpty()) {
            log.warn("Research produced no verified questions; provider returned {} source(s): {}",
                    res.sources().size(), res.sources().stream().map(Source::url).limit(5).toList());
        }
        return new Result(items, new ArrayList<>(used.values()));
    }

    static String norm(String u) {
        String x = u == null ? "" : u.trim().toLowerCase(Locale.ROOT);
        int scheme = x.indexOf("://");
        if (scheme >= 0) x = x.substring(scheme + 3);
        int q = x.indexOf('?');
        int h = x.indexOf('#');
        int cut = q < 0 ? h : (h < 0 ? q : Math.min(q, h));
        if (cut >= 0) x = x.substring(0, cut);
        if (x.startsWith("www.")) x = x.substring(4);
        while (x.endsWith("/")) x = x.substring(0, x.length() - 1);
        return x;
    }

    static String normTitle(String t) {
        return t == null ? "" : t.trim().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
    }
}
