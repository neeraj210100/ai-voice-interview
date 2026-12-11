package com.example.interviewer.service;

import com.example.interviewer.model.Models.*;
import com.fasterxml.jackson.databind.JsonNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class InterviewService {

    private static final Logger log = LoggerFactory.getLogger(InterviewService.class);
    private final Map<String, Session> sessions = new ConcurrentHashMap<>(); // in-memory only
    private final ClaudeClient claude;

    public InterviewService(ClaudeClient claude) { this.claude = claude; }

    public boolean aiEnabled() { return claude.enabled(); }

    public Session get(String id) {
        Session s = sessions.get(id);
        if (s == null) throw new NoSuchElementException("Interview session not found");
        return s;
    }

    // ---------------------------------------------------------------- start
    public StartResponse start(String resumeText, String role, String difficulty, int numQuestions) {
        Session s = new Session();
        s.id = UUID.randomUUID().toString();
        s.role = role.isBlank() ? "Software Engineer" : role.trim();
        s.difficulty = difficulty;
        s.resumeText = resumeText;
        numQuestions = Math.max(3, Math.min(numQuestions, 12));

        List<Question> plan = null;
        if (claude.enabled()) {
            try { plan = planWithAi(s, numQuestions); }
            catch (Exception e) { log.warn("AI question planning failed, using demo plan: {}", e.toString()); }
        }
        s.plan = plan != null && !plan.isEmpty() ? plan : demoPlan(s, numQuestions);
        sessions.put(s.id, s);

        String intro = "Hello, and thanks for joining. I'm your AI interviewer today for the "
                + s.role + " position. I've gone through your resume, and I'll ask you "
                + s.plan.size() + " questions. Take your time and answer as you would in a real interview. Let's begin. "
                + s.plan.get(0).question;
        Turn t = new Turn(); t.question = s.plan.get(0); s.turns.add(t);
        return new StartResponse(s.id, s.plan.size(), 0, intro, s.techStack);
    }

    private List<Question> planWithAi(Session s, int n) throws Exception {
        String system = """
                You are a senior engineer who has conducted hundreds of real technical interviews at product companies and
                services firms. You interview the way it is really done today: conversational, scenario-driven, probing the
                candidate's own resume claims, and always asking "why" and "what would you do if...". You never ask
                trivia-list questions in a row and never sound like a textbook.""";
        String user = """
                Target role: %s
                Difficulty: %s
                Number of main questions: %d

                Resume:
                \"\"\"
                %s
                \"\"\"

                STEP 1 - Read the resume and extract: candidateName, experienceLevel (e.g. "Fresher", "3 yrs", "7 yrs"),
                and techStack = the candidate's main technologies/frameworks/tools, most important first (max 10).

                STEP 2 - Write %d questions that will be spoken ALOUD on a voice call (short, natural, answerable in 1-2 minutes,
                no code-writing, no tables). Calibrate depth to experienceLevel and Difficulty. Follow this real-interview flow
                and set each question's "round" to one of: "Intro", "Core Tech", "Project Deep-Dive", "Scenario", "Design", "Behavioural".
                  1. Intro: ONE warm-up ("Walk me through your background..."), referencing something specific from the resume.
                  2. Core Tech (about 40%% of questions): cover EACH of the top technologies in techStack at least once.
                     Prefer practical, "how does it actually behave in production" questions over definitions, e.g. for Spring Boot:
                     bean lifecycle surprises, @Transactional pitfalls, N+1 queries, connection pool exhaustion, handling a slow downstream call.
                     Mention the technology by name and tie it to what the resume says they used it for.
                  3. Project Deep-Dive: pick specific projects/claims/numbers on the resume ("You mention you reduced latency by 40%% at X - how?").
                  4. Scenario: a realistic production situation ("Your service's p99 latency doubled after a release. Walk me through your first 30 minutes.").
                  5. Design (only if Intermediate/Advanced): a small trade-off or design question using their stack.
                  6. Behavioural: ONE question (conflict, failure, ownership), last.
                Every question must set "skill" to the specific technology it targets (or "General").
                Vary phrasing like a human interviewer: "Suppose...", "I see you've worked with...", "Let's say...".
                Do not repeat the same technology more than twice unless the stack is tiny.

                STEP 3 - For roughly half of the Core Tech / Project / Scenario questions add a "followUp": ONE short probing
                question an interviewer would ask after a typical answer (e.g. "And what if the table has 100 million rows?",
                "Why did you choose that over Kafka?"). Use null for the others.

                JSON schema:
                {"candidateName": string, "experienceLevel": string, "techStack": [string],
                 "questions": [{"round": string, "skill": string, "topic": string, "question": string, "followUp": string|null,
                                "idealAnswer": string (3-6 sentences: what a strong answer covers, incl. trade-offs),
                                "keyPoints": [string, 3-5 short points]}]}
                """.formatted(s.role, s.difficulty, n, s.resumeText, n);
        JsonNode root = claude.completeJson(system, user, 6000);
        if (root.hasNonNull("candidateName")) s.candidateName = root.get("candidateName").asText();
        s.experienceLevel = root.path("experienceLevel").asText("");
        root.path("techStack").forEach(t -> s.techStack.add(t.asText()));
        List<Question> out = new ArrayList<>();
        for (JsonNode q : root.path("questions")) {
            Question x = new Question();
            x.question = q.path("question").asText();
            x.round = q.path("round").asText("Core Tech");
            x.skill = q.path("skill").asText("General");
            x.topic = q.path("topic").asText();
            x.followUp = q.hasNonNull("followUp") ? q.get("followUp").asText() : null;
            x.idealAnswer = q.path("idealAnswer").asText();
            q.path("keyPoints").forEach(k -> x.keyPoints.add(k.asText()));
            if (!x.question.isBlank()) out.add(x);
        }
        return out;
    }

    // --------------------------------------------------------------- answer
    public AnswerResponse answer(String id, String answer) {
        Session s = get(id);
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
                return new AnswerResponse(false, true, curIdx, s.plan.size(), acknowledge(s, current, text) + " " + fu);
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
        String ack = current.followUpQuestion != null ? acknowledge(s, current, text) : acknowledge(s, current, current.candidateAnswer);
        return new AnswerResponse(false, false, next, s.plan.size(), (ack.isBlank() ? "Thank you. " : ack + " ") + q.question);
    }

    /** One short, natural reaction to the candidate's answer (no scoring, no hints at the answer key). */
    private String acknowledge(Session s, Turn t, String lastAnswer) {
        if (!claude.enabled()) return "Thanks, that's helpful.";
        try {
            String r = claude.complete(
                    "You are a friendly interviewer on a voice call. Reply with ONE short spoken sentence (max 20 words) reacting to the candidate's answer. "
                            + "Be neutral-to-warm, never reveal whether the answer was right or wrong, never give hints or the correct answer. No questions.",
                    "Question: " + (t.followUpQuestion != null && t.followUpAnswer != null ? t.followUpQuestion : t.question.question) + "\nCandidate answer: " + lastAnswer, 80);
            return r.trim();
        } catch (Exception e) {
            log.warn("ack failed: {}", e.toString());
            return "Thanks for that.";
        }
    }

    // --------------------------------------------------------------- report
    public Report report(String id) {
        Session s = get(id);
        if (s.report != null) return s.report;
        if (!s.finished()) throw new IllegalStateException("Interview is not finished yet");
        Report r = null;
        if (claude.enabled()) {
            try { r = evaluateWithAi(s); }
            catch (Exception e) { log.warn("AI evaluation failed, using demo scoring: {}", e.toString()); }
        }
        s.report = r != null ? r : demoReport(s);
        return s.report;
    }

    private Report evaluateWithAi(Session s) throws Exception {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.turns.size(); i++) {
            Turn t = s.turns.get(i);
            sb.append("Q").append(i + 1).append(": ").append(t.question.question).append('\n')
              .append("Reference answer: ").append(t.question.idealAnswer).append('\n')
              .append("Key points: ").append(String.join("; ", t.question.keyPoints)).append('\n')
              .append("Round: ").append(t.question.round).append(" | Skill: ").append(t.question.skill).append('\n')
              .append("Candidate answer (speech transcript, may contain recognition errors): ").append(t.candidateAnswer).append('\n');
            if (t.followUpQuestion != null)
                sb.append("Interviewer follow-up: ").append(t.followUpQuestion).append('\n')
                  .append("Candidate follow-up answer: ").append(t.followUpAnswer).append('\n');
            sb.append('\n');
        }
        String system = "You are a fair, rigorous interview evaluator. Score only on content. Candidate answers are speech transcripts; ignore minor transcription errors and filler words.";
        String user = """
                Role: %s   Difficulty: %s

                Resume excerpt:
                %s

                Interview transcript:
                %s
                Evaluate each question 0-10 (main answer plus follow-up answer together) against the reference answer and key points.
                Judge technical accuracy, depth, practical/production awareness and clarity, like a real hiring panel. Be specific and constructive.
                An empty/"(no answer given)" answer scores 0.
                JSON schema:
                {"verdict": "Strong Hire"|"Hire"|"Borderline"|"No Hire", "summary": string (3-5 sentences),
                 "strengths": [string], "improvements": [string],
                 "questions": [{"score": int 0-10, "feedback": string (2-4 sentences, about THIS answer),
                                "answerKey": string (a model answer, 3-6 sentences), "keyPoints": [string],
                                "missed": [string key points the candidate missed]}]}
                The "questions" array MUST have exactly %d items in the same order as the transcript.
                """.formatted(s.role, s.difficulty,
                s.resumeText.substring(0, Math.min(3000, s.resumeText.length())), sb, s.turns.size());
        JsonNode root = claude.completeJson(system, user, 6000);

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
            QuestionResult qr = new QuestionResult();
            qr.number = i + 1;
            qr.round = t.question.round; qr.skill = t.question.skill;
            qr.question = t.question.question;
            qr.candidateAnswer = t.candidateAnswer;
            qr.followUpQuestion = t.followUpQuestion; qr.followUpAnswer = t.followUpAnswer;
            qr.score = Math.max(0, Math.min(10, q.path("score").asInt(0)));
            qr.feedback = q.path("feedback").asText();
            qr.answerKey = q.path("answerKey").asText(t.question.idealAnswer);
            q.path("keyPoints").forEach(n -> qr.keyPoints.add(n.asText()));
            if (qr.keyPoints.isEmpty()) qr.keyPoints.addAll(t.question.keyPoints);
            q.path("missed").forEach(n -> qr.missed.add(n.asText()));
            total += qr.score;
            r.questions.add(qr);
        }
        r.overallScore = Math.round(total * 100f / (10 * s.turns.size()));
        return r;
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

    private Report demoReport(Session s) {
        Report r = new Report();
        int total = 0;
        for (int i = 0; i < s.turns.size(); i++) {
            Turn t = s.turns.get(i);
            QuestionResult qr = new QuestionResult();
            qr.number = i + 1; qr.round = t.question.round; qr.skill = t.question.skill; qr.question = t.question.question; qr.candidateAnswer = t.candidateAnswer;
            int words = t.candidateAnswer.startsWith("(no answer") ? 0 : t.candidateAnswer.split("\\s+").length;
            qr.score = Math.min(10, words / 8);
            qr.feedback = "DEMO MODE: score is only a rough length heuristic (" + words
                    + " words). Set ANTHROPIC_API_KEY for real content-based evaluation.";
            qr.answerKey = t.question.idealAnswer;
            qr.keyPoints.addAll(t.question.keyPoints);
            total += qr.score;
            r.questions.add(qr);
        }
        r.overallScore = Math.round(total * 100f / (10 * s.turns.size()));
        r.verdict = r.overallScore >= 70 ? "Hire" : r.overallScore >= 45 ? "Borderline" : "No Hire";
        r.summary = "Demo mode is active, so this evaluation is not AI-generated. Provide an Anthropic API key to get real feedback.";
        r.strengths.add("Completed the full interview");
        r.improvements.add("Enable AI mode for personalised feedback");
        return r;
    }
}
