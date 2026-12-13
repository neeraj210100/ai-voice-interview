package com.example.interviewer.service;

import com.example.interviewer.model.Models.*;
import com.fasterxml.jackson.databind.JsonNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class InterviewService {

    private static final Logger log = LoggerFactory.getLogger(InterviewService.class);
    private final Map<String, Session> sessions = new ConcurrentHashMap<>(); // in-memory only
    private final ClaudeClient claude;
    private static final List<SkillPattern> SKILL_PATTERNS = List.of(
            new SkillPattern("Spring Boot", Pattern.compile("(?i)\\bSpring\\s*Boot\\b")),
            new SkillPattern("JavaScript", Pattern.compile("(?i)\\bJavaScript\\b")),
            new SkillPattern("TypeScript", Pattern.compile("(?i)\\bTypeScript\\b")),
            new SkillPattern("LangChain", Pattern.compile("(?i)\\bLangChain\\b")),
            new SkillPattern("LlamaIndex", Pattern.compile("(?i)\\bLlamaIndex\\b")),
            new SkillPattern("OpenAI", Pattern.compile("(?i)\\bOpenAI\\b")),
            new SkillPattern("Anthropic", Pattern.compile("(?i)\\bAnthropic\\b")),
            new SkillPattern("PyTorch", Pattern.compile("(?i)\\bPyTorch\\b")),
            new SkillPattern("TensorFlow", Pattern.compile("(?i)\\bTensorFlow\\b")),
            new SkillPattern("RAG", Pattern.compile("(?i)\\bRAG\\b")),
            new SkillPattern("LLM", Pattern.compile("(?i)\\bLLMs?\\b")),
            new SkillPattern("Node.js", Pattern.compile("(?i)\\bNode(?:\\.js|JS)?\\b")),
            new SkillPattern("PostgreSQL", Pattern.compile("(?i)\\bPostgreSQL\\b")),
            new SkillPattern("MongoDB", Pattern.compile("(?i)\\bMongoDB\\b")),
            new SkillPattern("Kubernetes", Pattern.compile("(?i)\\bKubernetes\\b|\\bK8s\\b")),
            new SkillPattern(".NET", Pattern.compile("(?i)\\.NET\\b")),
            new SkillPattern("C++", Pattern.compile("(?i)(?<![A-Za-z0-9])C\\+\\+(?![A-Za-z0-9])")),
            new SkillPattern("C#", Pattern.compile("(?i)(?<![A-Za-z0-9])C#(?![A-Za-z0-9])")),
            new SkillPattern("Spring", Pattern.compile("(?i)\\bSpring\\b(?!\\s*Boot)")),
            new SkillPattern("Java", Pattern.compile("(?i)(?<![A-Za-z0-9])Java(?![A-Za-z0-9])")),
            new SkillPattern("Python", Pattern.compile("(?i)\\bPython\\b")),
            new SkillPattern("React", Pattern.compile("(?i)\\bReact\\b")),
            new SkillPattern("Angular", Pattern.compile("(?i)\\bAngular\\b")),
            new SkillPattern("Vue", Pattern.compile("(?i)\\bVue(?:\\.js)?\\b")),
            new SkillPattern("Kafka", Pattern.compile("(?i)\\bKafka\\b")),
            new SkillPattern("Redis", Pattern.compile("(?i)\\bRedis\\b")),
            new SkillPattern("MySQL", Pattern.compile("(?i)\\bMySQL\\b")),
            new SkillPattern("SQL", Pattern.compile("(?i)\\bSQL\\b")),
            new SkillPattern("AWS", Pattern.compile("(?i)\\bAWS\\b|Amazon Web Services")),
            new SkillPattern("Azure", Pattern.compile("(?i)\\bAzure\\b")),
            new SkillPattern("Google Cloud", Pattern.compile("(?i)\\b(?:GCP|Google Cloud)\\b")),
            new SkillPattern("Docker", Pattern.compile("(?i)\\bDocker\\b")),
            new SkillPattern("Terraform", Pattern.compile("(?i)\\bTerraform\\b")),
            new SkillPattern("Go", Pattern.compile("\\b(?:Go|Golang)\\b")),
            new SkillPattern("Rust", Pattern.compile("(?i)\\bRust\\b")),
            new SkillPattern("Ruby", Pattern.compile("(?i)\\bRuby\\b")),
            new SkillPattern("PHP", Pattern.compile("(?i)\\bPHP\\b")),
            new SkillPattern("GraphQL", Pattern.compile("(?i)\\bGraphQL\\b")),
            new SkillPattern("Elasticsearch", Pattern.compile("(?i)\\bElasticsearch\\b")),
            new SkillPattern("Django", Pattern.compile("(?i)\\bDjango\\b")),
            new SkillPattern("FastAPI", Pattern.compile("(?i)\\bFastAPI\\b")),
            new SkillPattern("Flask", Pattern.compile("(?i)\\bFlask\\b")),
            new SkillPattern("Microservices", Pattern.compile("(?i)\\bMicroservices?\\b"))
    );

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
        s.techStack.addAll(extractTechStack(resumeText + "\n" + s.role));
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
                     Mention the technology by name and tie it to what the resume says they used it for. Include relevant current engineering
                     practices and trends (such as resilience, observability, security, cloud cost, or AI integration) where they apply; do not
                     invent tools or experience that the resume does not mention.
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
        root.path("techStack").forEach(t -> addTechIfMissing(s.techStack, t.asText()));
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
        List<Question> out = new ArrayList<>();
        List<String> skills = s.techStack.isEmpty() ? List.of(s.role) : s.techStack;
        for (String skill : skills) {
            if (out.size() == n) break;
            out.add(technicalQuestion(skill, 0));
        }
        if (out.size() < n && !s.techStack.isEmpty()) out.add(projectQuestion(s.techStack.get(0)));
        if (out.size() < n && !s.techStack.isEmpty()) out.add(scenarioQuestion(s.techStack.get(0)));

        int extra = 1;
        int targetBeforeBehavioral = n >= 8 ? n - 1 : n;
        while (out.size() < targetBeforeBehavioral) {
            String skill = skills.get((extra - 1) % skills.size());
            out.add(technicalQuestion(skill, extra));
            extra++;
        }
        if (out.size() < n) out.add(behavioralQuestion(skills.get(0)));
        return out;
    }

    private List<String> extractTechStack(String text) {
        List<TechOccurrence> occurrences = new ArrayList<>();
        for (SkillPattern skill : SKILL_PATTERNS) {
            Matcher matcher = skill.pattern().matcher(text);
            if (matcher.find()) occurrences.add(new TechOccurrence(matcher.start(), skill.name()));
        }
        occurrences.sort(Comparator.comparingInt(TechOccurrence::position));
        List<String> stack = new ArrayList<>();
        for (TechOccurrence occurrence : occurrences) {
            addTechIfMissing(stack, occurrence.name());
            if (stack.size() == 10) break;
        }
        return stack;
    }

    private void addTechIfMissing(List<String> stack, String skill) {
        if (skill == null || skill.isBlank()) return;
        if (stack.stream().noneMatch(existing -> existing.equalsIgnoreCase(skill.trim()))) stack.add(skill.trim());
    }

    private Question technicalQuestion(String skill, int variant) {
        String normalized = skill.toLowerCase(Locale.ROOT);
        QuestionTemplate[] templates = switch (normalized) {
            case "java" -> new QuestionTemplate[]{
                    new QuestionTemplate("Java concurrency", "In the Java services on your resume, how would you choose between virtual threads and a bounded executor for a high-throughput API, and prevent a slow dependency from overwhelming it?", "A strong answer weighs runtime compatibility, blocking versus CPU-bound work, concurrency limits, backpressure, and downstream capacity.", "Runtime compatibility|Workload type|Concurrency limits|Backpressure", "How would you enforce a limit on concurrent calls to that dependency?"),
                    new QuestionTemplate("Java performance", "When a Java service has unpredictable latency or memory pressure in production, what evidence would you gather before changing the garbage collector or concurrency model?", "A strong answer uses metrics, traces, thread and heap diagnostics, workload characteristics, and a measured change with rollback criteria.", "Latency and allocation metrics|Thread and heap diagnostics|Workload profile|Measured change", "Which metric would tell you the change actually helped?")
            };
            case "spring boot", "spring" -> new QuestionTemplate[]{
                    new QuestionTemplate("Spring Boot transactions", "For the Spring Boot services on your resume, where would you draw a transaction boundary when a request updates the database and also calls a downstream service?", "A strong answer avoids holding a database transaction across a network call and discusses consistency, timeouts, retries, and an outbox or compensating action where appropriate.", "Transaction boundary|Network failure|Consistency strategy|Timeouts and retries", "How would you avoid publishing an event twice if the request is retried?"),
                    new QuestionTemplate("Spring Boot production", "A Spring Boot endpoint slows down as traffic grows. How would you check for database connection-pool saturation, N+1 queries, and slow downstream calls before scaling it?", "A strong answer follows traces and metrics, inspects query counts and plans, checks pool wait time, and fixes the measured bottleneck before scaling.", "Distributed traces|Pool saturation|Query behavior|Measured bottleneck", "What signal would distinguish pool exhaustion from a slow database query?")
            };
            case "postgresql", "mysql", "sql" -> new QuestionTemplate[]{
                    new QuestionTemplate(skill + " query performance", "A query behind a production endpoint becomes slow as its table grows. How would you use the query plan and workload data to decide whether an index is the right fix?", "A strong answer examines the actual plan, selectivity, row counts, write overhead, and representative query patterns before validating with latency measurements.", "Execution plan|Selectivity|Write overhead|Measured validation", "How would you check that the new index has not made writes or other queries worse?"),
                    new QuestionTemplate(skill + " reliability", "How would you handle database connection-pool pressure when application traffic spikes but the database has limited capacity?", "A strong answer covers pool sizing, bounded concurrency, timeouts, queueing, load shedding, and database-side monitoring.", "Pool sizing|Bounded concurrency|Timeouts|Database monitoring", "What would you do with requests waiting longer than the service's latency budget?")
            };
            case "kafka" -> new QuestionTemplate[]{
                    new QuestionTemplate("Kafka reliability", "Your Kafka consumer is falling behind and some messages may be delivered more than once. How would you investigate the lag and make processing safe to retry?", "A strong answer checks consumer lag, partition balance, processing time, offset commits, idempotency, and the delivery guarantees required by the business flow.", "Consumer lag|Partition balance|Offset strategy|Idempotent processing", "How would you make a database update and offset commit safe across a crash?"),
                    new QuestionTemplate("Kafka scaling", "How would you choose Kafka partition keys and consumer parallelism for an event stream that needs both ordering and higher throughput?", "A strong answer explains per-key ordering, partition count limits, hot keys, consumer group behavior, and the trade-offs involved in changing partitions.", "Ordering scope|Partition key|Hot partitions|Consumer group limits", "What would you do if one customer became a hot key?")
            };
            case "react" -> new QuestionTemplate[]{
                    new QuestionTemplate("React performance", "A React screen becomes slow as its data and component tree grow. How would you find the actual bottleneck before adding memoization or moving more work to the client?", "A strong answer uses profiling, checks render frequency and data volume, and considers state boundaries, network payloads, and server/client rendering trade-offs.", "Profiler evidence|Render frequency|State boundaries|Rendering trade-offs", "How would you confirm that memoization reduced user-visible latency?")
            };
            case "typescript", "javascript", "node.js" -> new QuestionTemplate[]{
                    new QuestionTemplate(skill + " runtime", "How would you keep a " + skill + " service responsive when one request path performs slow I/O or unexpectedly expensive work?", "A strong answer distinguishes event-loop or runtime blocking from I/O wait, bounds concurrency, applies timeouts, and observes saturation.", "Runtime blocking|Bounded concurrency|Timeouts|Runtime metrics", "How would you detect event-loop blocking in production?"),
                    new QuestionTemplate(skill + " reliability", "How do you validate untrusted data at a " + skill + " service boundary and keep failures observable without leaking sensitive information?", "A strong answer covers runtime validation, safe error responses, structured logs, tracing, and redaction of secrets and personal data.", "Runtime validation|Safe errors|Structured observability|Sensitive-data redaction", "Where would you validate a payload shared across multiple services?")
            };
            case "python", "django", "fastapi", "flask" -> new QuestionTemplate[]{
                    new QuestionTemplate(skill + " concurrency", "For the " + skill + " workloads on your resume, how would you decide between asynchronous I/O, multiple worker processes, and a task queue as traffic increases?", "A strong answer distinguishes I/O-bound and CPU-bound work, explains worker and queue limits, and includes timeouts and backpressure.", "Workload type|Concurrency model|Worker limits|Backpressure", "How would you prevent a burst of queued work from exhausting memory?"),
                    new QuestionTemplate(skill + " production", "A " + skill + " API has rising latency under load. What measurements would you use to determine whether the bottleneck is application CPU, database access, or external I/O?", "A strong answer combines request traces, CPU and memory metrics, query timing, and dependency latency before making a targeted change.", "Tracing|CPU and memory|Query timing|Dependency latency", "How would you separate queueing time from execution time?")
            };
            case "aws", "azure", "google cloud" -> new QuestionTemplate[]{
                    new QuestionTemplate(skill + " architecture", "For a service running on " + skill + ", how would you balance availability, least-privilege access, and cost as request volume grows?", "A strong answer explains failure domains, identity and access boundaries, autoscaling limits, observability, and cost attribution.", "Failure domains|Least privilege|Scaling limits|Cost visibility", "How would you detect that autoscaling is increasing cost without improving latency?"),
                    new QuestionTemplate(skill + " reliability", "A dependency in your " + skill + " environment is degraded in one region. How would you reduce customer impact and verify recovery without creating a retry storm?", "A strong answer uses health signals, bounded retries, traffic shifting or failover, and clear recovery checks.", "Health signals|Bounded retries|Traffic management|Recovery validation", "What signal would make you shift traffic back to the recovered region?")
            };
            case "kubernetes" -> new QuestionTemplate[]{
                    new QuestionTemplate("Kubernetes operations", "A Kubernetes deployment rolls out successfully, but users see intermittent errors and restarts. How would you investigate readiness, liveness, resource limits, and rollout behavior?", "A strong answer distinguishes startup and readiness from liveness, inspects events and resource pressure, and uses staged rollouts with observable health criteria.", "Probe semantics|Events and metrics|Resource pressure|Rollout safety", "How can an overly aggressive liveness probe make an outage worse?"),
                    new QuestionTemplate("Kubernetes scaling", "How would you decide whether a Kubernetes workload needs more replicas, more resources per pod, or a change to its request handling?", "A strong answer uses utilization and saturation metrics, considers startup and scheduling constraints, and verifies the bottleneck before scaling.", "Utilization versus saturation|Pod scheduling|Request handling|Measured validation", "What happens if the autoscaler reacts to the wrong metric?")
            };
            case "docker" -> new QuestionTemplate[]{
                    new QuestionTemplate("Docker security", "How would you make a Docker image for a production service smaller and safer without making builds difficult to reproduce?", "A strong answer covers multi-stage builds, minimal trusted base images, pinned dependencies, non-root execution, and image scanning.", "Multi-stage build|Trusted base image|Reproducibility|Non-root and scanning", "How would you prove the deployed image matches the artifact that passed CI?")
            };
            case "redis" -> new QuestionTemplate[]{
                    new QuestionTemplate("Redis caching", "A Redis-backed cache reduces database load, but users occasionally see stale data or a sudden miss spike. How would you reason about invalidation, TTLs, and stampedes?", "A strong answer describes consistency requirements, bounded TTLs, invalidation ownership, request coalescing, and cache health metrics.", "Consistency requirements|TTL and invalidation|Stampede control|Cache metrics", "How would you keep a popular key from causing a thundering herd on expiry?")
            };
            case "langchain", "llamaindex", "openai", "anthropic", "rag", "llm" -> new QuestionTemplate[]{
                    new QuestionTemplate(skill + " in production", "For the " + skill + " work on your resume, how would you evaluate a retrieval-augmented AI feature before release and keep it safe, useful, and affordable in production?", "A strong answer covers representative evaluation data, retrieval quality, grounded responses, prompt-injection and privacy risks, model/version tracking, and latency and cost monitoring.", "Evaluation set|Retrieval and grounding|Safety and privacy|Version, latency, and cost monitoring", "How would you tell whether a bad answer came from retrieval or from the model?"),
                    new QuestionTemplate(skill + " reliability", "An AI feature using " + skill + " starts producing inconsistent answers after a model or prompt change. How would you detect the regression and roll it out safely?", "A strong answer uses versioned prompts and models, offline and online evaluations, a staged rollout, and monitoring for quality, safety, latency, and cost.", "Versioned changes|Offline and online evaluation|Staged rollout|Quality and cost signals", "How would you keep an evaluation set from leaking into the prompt or training data?")
            };
            case "microservices" -> new QuestionTemplate[]{
                    new QuestionTemplate("Service boundaries", "When a request crosses several services, how would you make failures diagnosable and keep one slow dependency from exhausting the whole request path?", "A strong answer covers tracing, timeouts, bounded retries, circuit breaking or load shedding, and clear ownership of service boundaries.", "Distributed tracing|Timeout budgets|Bounded retries|Failure isolation", "How would you avoid retrying the same failed operation at every service layer?")
            };
            default -> new QuestionTemplate[]{
                    new QuestionTemplate(skill + " in production", "I see " + skill + " on your resume. Tell me how you have used it, then explain how you would diagnose a production issue involving performance, reliability, or security in that part of the system.", "A strong answer connects hands-on use of the named technology to a systematic diagnosis, relevant observability, trade-offs, and a verified fix.", "Specific use case|Failure hypothesis|Relevant observability|Verified fix", "What signal would you check first, and why?")
            };
        };
        QuestionTemplate template = templates[variant % templates.length];
        return createQuestion("Core Tech", skill, template);
    }

    private Question projectQuestion(String skill) {
        return createQuestion("Project Deep-Dive", skill, new QuestionTemplate(
                "Resume project", "Your resume lists " + skill + ". Walk me through a project where you used it: what did you build, what was the hardest technical trade-off, and how did you measure the result?",
                "A strong answer explains the problem, the candidate's own contribution, why the technology and design were chosen, and a measurable outcome.",
                "Problem context|Own contribution|Technical trade-off|Measured outcome", "What alternative did you consider, and what would make you choose it now?"));
    }

    private Question scenarioQuestion(String skill) {
        return createQuestion("Scenario", skill, new QuestionTemplate(
                "Production scenario", "Suppose a service using " + skill + " shows rising p99 latency and intermittent failures after a release. How would you investigate, limit customer impact, and decide what to change?",
                "A strong answer prioritizes impact, uses metrics and traces to isolate the regression, mitigates safely, and verifies the fix with explicit recovery criteria.",
                "Impact assessment|Metrics and traces|Safe mitigation|Recovery criteria", "What would you roll back or disable first if the impact kept growing?"));
    }

    private Question behavioralQuestion(String skill) {
        Question question = createQuestion("Behavioural", skill, new QuestionTemplate(
                "Ownership", "Tell me about a time you took ownership of a difficult issue involving " + skill + ". How did you work with others, and what changed as a result?",
                "A strong answer gives a specific situation, the candidate's actions and collaboration, and a concrete outcome or lesson.",
                "Specific situation|Personal actions|Collaboration|Outcome and learning", null));
        return question;
    }

    private Question createQuestion(String round, String skill, QuestionTemplate template) {
        Question question = new Question();
        question.question = template.question();
        question.topic = template.topic();
        question.round = round;
        question.skill = skill;
        question.followUp = template.followUp();
        question.idealAnswer = template.idealAnswer();
        question.keyPoints.addAll(Arrays.asList(template.keyPoints().split("\\|")));
        return question;
    }

    private record SkillPattern(String name, Pattern pattern) {}
    private record TechOccurrence(int position, String name) {}
    private record QuestionTemplate(String topic, String question, String idealAnswer, String keyPoints, String followUp) {}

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
