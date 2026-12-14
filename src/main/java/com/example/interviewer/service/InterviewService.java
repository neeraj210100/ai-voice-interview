package com.example.interviewer.service;

import com.example.interviewer.model.Models.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.Collectors;

@Service
public class InterviewService {

    private static final Logger log = LoggerFactory.getLogger(InterviewService.class);
    private final Map<String, Session> sessions = new java.util.concurrent.ConcurrentHashMap<>(); // in-memory only
    private final ExecutorService pool = Executors.newFixedThreadPool(4);
    private final AiProviderRouter ai;
    private final QuestionResearchService research;
    private final ObjectMapper mapper;

    public InterviewService(AiProviderRouter ai, QuestionResearchService research, ObjectMapper mapper) {
        this.ai = ai;
        this.research = research;
        this.mapper = mapper;
    }

    @PreDestroy
    void shutdown() { pool.shutdownNow(); }

    public boolean aiEnabled() { return ai.enabled(); }
    public String aiProvider() { return ai.displayName(); }

    public Session get(String id) {
        Session s = sessions.get(id);
        if (s == null) throw new NoSuchElementException("Interview session not found");
        return s;
    }

    // ------------------------------------------------------------ create + prepare (async)
    /** Registers the session and prepares it in the background (profile -> web research -> question plan). */
    public String create(String resumeText, String role, String difficulty, int numQuestions) {
        Session s = new Session();
        s.id = UUID.randomUUID().toString();
        s.role = role == null || role.isBlank() ? "Software Engineer" : role.trim();
        s.difficulty = difficulty;
        s.resumeText = resumeText;
        s.stage = "Reading your resume";
        sessions.put(s.id, s);
        int n = Math.max(3, Math.min(numQuestions, 12));
        pool.submit(() -> prepare(s, n));
        return s.id;
    }

    public PrepareStatus prepareStatus(String id) {
        Session s = get(id);
        return new PrepareStatus(s.status, s.stage, s.error, s.plan.size(), s.techStack, s.intro,
                s.sources.size(), s.researchNote);
    }

    private void prepare(Session s, int n) {
        try {
            List<Question> plan = null;
            if (ai.enabled()) {
                s.stage = "Analysing your resume and tech stack";
                try { extractProfile(s); }
                catch (Exception e) { log.warn("Profile extraction failed: {}", e.toString()); }

                List<ResearchItem> items = List.of();
                s.stage = "Researching trending interview questions online";
                try {
                    QuestionResearchService.Result r = research.fetch(s);
                    items = r.items();
                    s.sources = r.sources();
                    s.researchNote = items.isEmpty()
                            ? "Live web research found no verifiable sources, so questions come from your resume and expert knowledge."
                            : "Questions were informed by " + r.sources().size() + " recent web sources (listed in your report).";
                } catch (Exception e) {
                    log.warn("Web research failed: {}", e.toString());
                    s.researchNote = "Live web research was unavailable (" + brief(e)
                            + "), so questions come from your resume and expert knowledge.";
                }

                s.stage = "Designing your interview";
                try { plan = planWithAi(s, n, items); }
                catch (Exception e) { log.warn("AI question planning failed, using demo plan: {}", e.toString()); }
            } else {
                s.researchNote = "Demo mode (no API key): no web research was done.";
            }
            if (plan == null || plan.isEmpty()) plan = demoPlan(s, n);

            Turn first = new Turn();
            first.question = plan.get(0);
            s.turns.add(first);
            String name = "Candidate".equals(s.candidateName) ? "" : " " + s.candidateName.split("\\s+")[0];
            String stack = s.techStack.isEmpty() ? "" : " I'll focus on your " + String.join(", ",
                    s.techStack.subList(0, Math.min(4, s.techStack.size()))) + " experience and on what's being asked in interviews lately.";
            s.intro = "Hello" + name + ", and thanks for joining. I'm your AI interviewer today for the " + s.role
                    + " position. I've gone through your resume." + stack + " I'll ask you " + plan.size()
                    + " questions, with a few follow-ups. Take your time and answer as you would in a real interview. Let's begin. "
                    + first.question.question;
            s.plan = plan;               // volatile writes last, so pollers never see a half-built session
            s.stage = "Ready";
            s.status = "READY";
        } catch (Exception e) {
            log.error("Prepare failed", e);
            s.error = "Could not prepare the interview: " + brief(e);
            s.status = "FAILED";
        }
    }

    private static String brief(Exception e) {
        String m = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage().replaceAll("\\s+", " ");
        return m.length() > 160 ? m.substring(0, 160) + "…" : m;
    }

    private void extractProfile(Session s) throws Exception {
        JsonNode r = ai.completeJson("You extract structured data from resumes.",
                "Role applied for: " + s.role + "\nResume:\n\"\"\"\n" + s.resumeText + "\n\"\"\"\n\n"
                        + "Return {\"candidateName\": string, \"experienceLevel\": string (e.g. \"Fresher\", \"3 years\"), "
                        + "\"techStack\": [up to 10 main technologies/frameworks/tools the candidate actually uses, most important first, "
                        + "short canonical names like \"Spring Boot\", \"PostgreSQL\", \"Kafka\"]}", 700);
        if (r.hasNonNull("candidateName")) s.candidateName = r.get("candidateName").asText();
        s.experienceLevel = r.path("experienceLevel").asText("");
        List<String> stack = new ArrayList<>();
        r.path("techStack").forEach(t -> { if (!t.asText().isBlank()) stack.add(t.asText().trim()); });
        s.techStack = List.copyOf(stack);
    }

    private List<Question> planWithAi(Session s, int n, List<ResearchItem> items) throws Exception {
        String system = """
                You are a senior engineer who has conducted hundreds of real technical interviews at product companies and
                services firms. You interview the way it is really done today: conversational, scenario-driven, probing the
                candidate's own resume claims, and always asking "why" and "what would you do if...". You never ask
                trivia-list questions in a row and never sound like a textbook.""";
        String researched = mapper.writeValueAsString(items.subList(0, Math.min(18, items.size())));
        String user = """
                Target role: %s
                Difficulty: %s
                Candidate experience: %s
                Candidate tech stack (from resume): %s
                Number of main questions: %d

                Resume:
                \"\"\"
                %s
                \"\"\"

                TRENDING QUESTIONS RESEARCHED FROM THE WEB THIS SESSION (may be empty):
                %s

                Write %d questions that will be spoken ALOUD on a voice call (short, natural, answerable in 1-2 minutes,
                no code-writing, no tables). Calibrate depth to the experience and difficulty. Follow this real-interview flow and set
                each question's "round" to one of: "Intro", "Core Tech", "Project Deep-Dive", "Scenario", "Design", "Behavioural".
                  1. Intro: ONE warm-up referencing something specific from the resume.
                  2. Core Tech (about 40%% of questions): cover EACH of the top technologies at least once. Base AT LEAST 60%% of
                     the Core Tech and Scenario questions on the researched trending questions above: re-word each into natural
                     spoken form, tie it to what the candidate's resume says they built, and keep the underlying concept.
                     For those, copy "sourceTitle" and "sourceUrl" EXACTLY from the researched item. For all other questions set both to null.
                  3. Project Deep-Dive: specific projects/claims/numbers on the resume.
                  4. Scenario: a realistic production situation.
                  5. Design (only for Intermediate/Advanced): a small trade-off or design question using their stack.
                  6. Behavioural: ONE question, last.
                Every question sets "skill" to the specific technology it targets (or "General").
                Vary phrasing like a human interviewer ("Suppose...", "I see you've worked with...").

                For roughly half of the Core Tech / Project / Scenario questions add a "followUp": ONE short probing question an
                interviewer would ask after a typical answer. Use null for the others.

                JSON schema:
                {"questions": [{"round": string, "skill": string, "topic": string, "question": string, "followUp": string|null,
                                "sourceTitle": string|null, "sourceUrl": string|null,
                                "idealAnswer": string (3-6 sentences: what a strong answer covers, incl. trade-offs),
                                "keyPoints": [string, 3-5 short points]}]}
                """.formatted(s.role, s.difficulty,
                s.experienceLevel.isBlank() ? "unknown" : s.experienceLevel,
                s.techStack.isEmpty() ? "(infer from resume)" : String.join(", ", s.techStack),
                n, s.resumeText, researched, n);
        JsonNode root = ai.completeJson(system, user, 7000);

        Set<String> allowed = items.stream().map(i -> QuestionResearchService.norm(i.sourceUrl())).collect(Collectors.toSet());
        List<Question> out = new ArrayList<>();
        for (JsonNode q : root.path("questions")) {
            Question x = new Question();
            x.question = q.path("question").asText();
            x.round = q.path("round").asText("Core Tech");
            x.skill = q.path("skill").asText("General");
            x.topic = q.path("topic").asText();
            x.followUp = q.hasNonNull("followUp") ? q.get("followUp").asText() : null;
            String url = q.hasNonNull("sourceUrl") ? q.get("sourceUrl").asText() : null;
            if (url != null && allowed.contains(QuestionResearchService.norm(url))) {   // never show an unverified link
                x.sourceUrl = url;
                x.sourceTitle = q.hasNonNull("sourceTitle") ? q.get("sourceTitle").asText() : url;
            }
            x.idealAnswer = q.path("idealAnswer").asText();
            q.path("keyPoints").forEach(k -> x.keyPoints.add(k.asText()));
            if (!x.question.isBlank()) out.add(x);
        }
        return out;
    }

    // --------------------------------------------------------------- answer
    public AnswerResponse answer(String id, String answer) {
        Session s = get(id);
        if (!"READY".equals(s.status)) throw new IllegalStateException("Interview is not ready yet");
        if (s.turns.isEmpty() || s.turns.get(s.turns.size() - 1).complete())
            throw new IllegalStateException("No pending question");
        Turn current = s.turns.get(s.turns.size() - 1);
        String text = (answer == null || answer.isBlank()) ? "(no answer given)" : answer.trim();
        int curIdx = s.turns.size() - 1;

        if (current.candidateAnswer == null) {
            current.candidateAnswer = text;
            // Real interviewers probe: ask the planned follow-up once, if the candidate actually answered.
            String fu = current.question.followUp;
            if (fu != null && !fu.isBlank() && !text.startsWith("(no answer")) {
                current.followUpQuestion = fu;
                return new AnswerResponse(false, true, curIdx, s.plan.size(), acknowledge(current, text) + " " + fu);
            }
        } else {
            current.followUpAnswer = text;
        }

        int next = s.turns.size();
        if (next >= s.plan.size()) {
            return new AnswerResponse(true, false, curIdx, s.plan.size(),
                    "That was the last question. Thank you for your time. I'm preparing your feedback now.");
        }
        Question q = s.plan.get(next);
        Turn t = new Turn(); t.question = q; s.turns.add(t);
        String ack = acknowledge(current, text);
        return new AnswerResponse(false, false, next, s.plan.size(), (ack.isBlank() ? "Thank you. " : ack + " ") + q.question);
    }

    /** One short, natural reaction to the candidate's answer (no scoring, no hints at the answer key). */
    private String acknowledge(Turn t, String lastAnswer) {
        if (!ai.enabled()) return "Thanks, that's helpful.";
        try {
            String asked = t.followUpQuestion != null && t.followUpAnswer != null ? t.followUpQuestion : t.question.question;
            return ai.complete(
                    "You are a friendly interviewer on a voice call. Reply with ONE short spoken sentence (max 20 words) reacting to the candidate's answer. "
                            + "Be neutral-to-warm, never reveal whether the answer was right or wrong, never give hints or the correct answer. No questions.",
                    "Question: " + asked + "\nCandidate answer: " + lastAnswer, 80).trim();
        } catch (Exception e) {
            log.warn("ack failed: {}", e.toString());
            return "Thanks for that.";
        }
    }

    // --------------------------------------------------------------- report
    public synchronized Report report(String id) {
        Session s = get(id);
        if (s.report != null) return s.report;
        if (!s.finished()) throw new IllegalStateException("Interview is not finished yet");
        Report r = null;
        boolean aiEvaluationFailed = false;
        if (ai.enabled()) {
            try { r = evaluateWithAi(s); }
            catch (Exception e) {
                log.warn("AI evaluation failed, using demo scoring: {}", e.toString());
                aiEvaluationFailed = true;
            }
        }
        if (r == null) r = demoReport(s, aiEvaluationFailed);
        r.skillScores = skillScores(r);
        r.sources = s.sources;
        r.researchNote = s.researchNote;
        s.report = r;
        return r;
    }

    private Report evaluateWithAi(Session s) throws Exception {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.turns.size(); i++) {
            Turn t = s.turns.get(i);
            sb.append("Q").append(i + 1).append(": ").append(t.question.question).append('\n')
              .append("Round: ").append(t.question.round).append(" | Skill: ").append(t.question.skill).append('\n')
              .append("Reference answer: ").append(t.question.idealAnswer).append('\n')
              .append("Key points: ").append(String.join("; ", t.question.keyPoints)).append('\n')
              .append("Candidate answer (speech transcript, may contain recognition errors): ").append(t.candidateAnswer).append('\n');
            if (t.followUpQuestion != null)
                sb.append("Interviewer follow-up: ").append(t.followUpQuestion).append('\n')
                  .append("Candidate follow-up answer: ").append(t.followUpAnswer).append('\n');
            sb.append('\n');
        }
        String system = "You are a fair, rigorous interview panel evaluator following standard structured-interview practice: "
                + "score against a fixed rubric, justify with evidence from the answer, and calibrate to the candidate's experience level. "
                + "Candidate answers are speech transcripts; ignore minor transcription errors and filler words.";
        String user = """
                Role: %s   Difficulty: %s   Experience: %s

                Resume excerpt:
                %s

                Interview transcript:
                %s
                Evaluate each question (main answer and follow-up answer together) against the reference answer and key points.
                Rubric, each dimension 0-5: accuracy (technical correctness), depth (internals, trade-offs, edge cases),
                practical (real production/hands-on experience, concrete examples), communication (structure and clarity; STAR for behavioural).
                "score" is 0-10 overall for the question. An empty/"(no answer given)" answer scores 0 everywhere.
                The answer key must be what a strong candidate would say in an interview, covering trade-offs, not a textbook definition.

                JSON schema:
                {"verdict": "Strong Hire"|"Hire"|"Borderline"|"No Hire", "summary": string (3-5 sentences),
                 "strengths": [string], "improvements": [string],
                 "questions": [{"score": int, "rubric": {"accuracy": int, "depth": int, "practical": int, "communication": int},
                                "feedback": string (2-4 sentences about THIS answer, citing what they said),
                                "answerKey": string (model answer, 4-7 sentences),
                                "keyPoints": [string], "missed": [string key points the candidate missed],
                                "commonMistakes": [string, 2-3 mistakes candidates typically make on this question],
                                "tip": string (one sentence: how to phrase/structure this answer better in a real interview)}]}
                The "questions" array MUST have exactly %d items in the same order as the transcript.
                """.formatted(s.role, s.difficulty, s.experienceLevel,
                s.resumeText.substring(0, Math.min(3000, s.resumeText.length())), sb, s.turns.size());
        JsonNode root = ai.completeJson(system, user, 9000);

        Report r = new Report();
        r.verdict = root.path("verdict").asText("Borderline");
        r.summary = root.path("summary").asText();
        root.path("strengths").forEach(n -> r.strengths.add(n.asText()));
        root.path("improvements").forEach(n -> r.improvements.add(n.asText()));
        JsonNode qs = root.path("questions");
        int total = 0;
        for (int i = 0; i < s.turns.size(); i++) {
            Turn t = s.turns.get(i);
            JsonNode q = qs.path(i);
            QuestionResult qr = baseResult(i, t);
            qr.score = Math.max(0, Math.min(10, q.path("score").asInt(0)));
            qr.standard = standardOf(qr.score);
            Map<String, Integer> rub = new LinkedHashMap<>();
            for (String k : List.of("accuracy", "depth", "practical", "communication"))
                rub.put(k, Math.max(0, Math.min(5, q.path("rubric").path(k).asInt(0))));
            qr.rubric = rub;
            qr.feedback = q.path("feedback").asText();
            qr.answerKey = q.path("answerKey").asText(t.question.idealAnswer);
            q.path("keyPoints").forEach(n -> qr.keyPoints.add(n.asText()));
            if (qr.keyPoints.isEmpty()) qr.keyPoints.addAll(t.question.keyPoints);
            q.path("missed").forEach(n -> qr.missed.add(n.asText()));
            q.path("commonMistakes").forEach(n -> qr.commonMistakes.add(n.asText()));
            qr.tip = q.path("tip").asText("");
            total += qr.score;
            r.questions.add(qr);
        }
        r.overallScore = Math.round(total * 100f / (10 * s.turns.size()));
        return r;
    }

    private QuestionResult baseResult(int i, Turn t) {
        QuestionResult qr = new QuestionResult();
        qr.number = i + 1;
        qr.round = t.question.round;
        qr.skill = t.question.skill;
        qr.question = t.question.question;
        qr.candidateAnswer = t.candidateAnswer;
        qr.followUpQuestion = t.followUpQuestion;
        qr.followUpAnswer = t.followUpAnswer;
        qr.sourceTitle = t.question.sourceTitle;
        qr.sourceUrl = t.question.sourceUrl;
        return qr;
    }

    private static String standardOf(int score) {
        return score >= 9 ? "Exceeds the bar" : score >= 7 ? "Meets the bar" : score >= 4 ? "Partially meets the bar" : "Does not meet the bar";
    }

    private List<SkillScore> skillScores(Report r) {
        Map<String, List<Integer>> by = new LinkedHashMap<>();
        for (QuestionResult q : r.questions) {
            String k = q.skill == null || q.skill.isBlank() ? "General" : q.skill;
            by.computeIfAbsent(k, x -> new ArrayList<>()).add(q.score);
        }
        List<SkillScore> out = new ArrayList<>();
        by.forEach((k, v) -> out.add(new SkillScore(k,
                Math.round(v.stream().mapToInt(Integer::intValue).average().orElse(0) * 10) / 10.0)));
        return out;
    }

    // ------------------------------------------------------------ demo mode
    private List<Question> demoPlan(Session s, int n) {
        String[][] bank = {
            {"Tell me about yourself and what drew you to the " + s.role + " role.", "Background",
                "A strong answer gives a concise career narrative, highlights relevant experience and links it to the role's requirements.",
                "Concise narrative|Relevant experience|Motivation for this role"},
            {"Walk me through the project on your resume that you're proudest of. What was your specific contribution?", "Projects",
                "A strong answer explains the problem, the architecture or approach, the candidate's own contribution, and measurable results.",
                "Problem context|Own contribution|Technical decisions|Measurable outcome"},
            {"Describe a difficult technical problem you faced and how you debugged or solved it.", "Problem solving",
                "A strong answer uses a clear structure: symptoms, hypotheses, how they were tested, the root cause, the fix and lessons learned.",
                "Structured approach|Root cause|Fix and verification|Lessons learned"},
            {"How do you ensure the quality and maintainability of the code you write?", "Engineering practices",
                "Covers automated testing, code review, clean design, CI/CD, documentation and monitoring, with concrete examples.",
                "Testing|Code review|CI/CD|Concrete example"},
            {"Tell me about a time you disagreed with a teammate. How did you handle it?", "Behavioural",
                "A strong STAR answer: situation, the disagreement, listening and data-driven resolution, and a positive outcome or learning.",
                "STAR structure|Empathy|Data-driven resolution|Outcome"},
            {"How do you stay current with new technologies, and what have you learned recently?", "Growth",
                "Names specific resources and a recent concrete learning that was applied in practice.",
                "Specific sources|Recent example|Applied learning"},
            {"Where do you see your career in the next three to five years?", "Career goals",
                "Realistic, role-aligned goals showing ambition and awareness of the skills they need to build.",
                "Realistic goals|Alignment with role|Skill development"},
        };
        List<Question> out = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            String[] b = bank[i % bank.length];
            Question q = new Question();
            q.question = b[0]; q.topic = b[1]; q.idealAnswer = b[2]; q.round = "Demo"; q.skill = "General";
            q.keyPoints.addAll(Arrays.asList(b[3].split("\\|")));
            out.add(q);
        }
        return out;
    }

    private Report demoReport(Session s, boolean aiEvaluationFailed) {
        Report r = new Report();
        String providerKey = ai.apiKeyEnvironmentVariable();
        String providerName = ai.displayName();
        int total = 0;
        for (int i = 0; i < s.turns.size(); i++) {
            Turn t = s.turns.get(i);
            QuestionResult qr = baseResult(i, t);
            int words = t.candidateAnswer.startsWith("(no answer") ? 0 : t.candidateAnswer.split("\\s+").length;
            qr.score = Math.min(10, words / 8);
            qr.standard = standardOf(qr.score);
            qr.feedback = aiEvaluationFailed
                    ? "AI evaluation failed; this is only a rough word-count estimate. Check the server logs and verify "
                            + providerKey + ", account access, and the configured model."
                    : "DEMO MODE: score is only a rough length heuristic (" + words
                            + " words). Set " + providerKey + " for real content-based evaluation.";
            qr.answerKey = t.question.idealAnswer;
            qr.keyPoints.addAll(t.question.keyPoints);
            total += qr.score;
            r.questions.add(qr);
        }
        r.overallScore = Math.round(total * 100f / (10 * s.turns.size()));
        r.verdict = r.overallScore >= 70 ? "Hire" : r.overallScore >= 45 ? "Borderline" : "No Hire";
        r.summary = aiEvaluationFailed
                ? "AI evaluation failed, so this report uses a rough word-count estimate instead of AI-generated feedback. Check the server logs and verify "
                        + providerKey + ", API access, and model configuration."
                : "Demo mode is active because no " + providerName + " API key is configured, so this evaluation is not AI-generated. Set "
                        + providerKey + " to get real feedback.";
        r.strengths.add("Completed the full interview");
        r.improvements.add(aiEvaluationFailed
                ? "Resolve the " + providerName + " API configuration to get personalised feedback"
                : "Set " + providerKey + " for personalised feedback");
        return r;
    }
}
