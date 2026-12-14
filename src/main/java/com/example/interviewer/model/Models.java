package com.example.interviewer.model;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public final class Models {
    private Models() {}

    public record Source(String title, String url) {}

    /** A trending question found on the web (paraphrased), with the page it came from. */
    public record ResearchItem(String skill, String question, String whyTrending, String sourceTitle, String sourceUrl) {}

    /** One planned question with a private answer key (revealed only in the report). */
    public static class Question {
        public String question;
        public String topic;
        public String round;            // Intro, Core Tech, Project Deep-Dive, Scenario, Design, Behavioural
        public String skill;            // tech from the resume this question targets
        public String followUp;         // live probing question (may be null)
        public String sourceTitle;      // set when adapted from a researched web question
        public String sourceUrl;
        public String idealAnswer;
        public List<String> keyPoints = new ArrayList<>();
    }

    public static class Turn {
        public Question question;
        public String candidateAnswer;
        public String followUpQuestion; // set once the follow-up has been asked
        public String followUpAnswer;
        public boolean complete() {
            return candidateAnswer != null && (followUpQuestion == null || followUpAnswer != null);
        }
    }

    public static class Session {
        public String id;
        public String role;
        public String difficulty;
        public String resumeText;
        public volatile String candidateName = "Candidate";
        public volatile String experienceLevel = "";
        public volatile List<String> techStack = List.of();
        public volatile List<Source> sources = List.of();
        public volatile String researchNote = "";
        public volatile String status = "PREPARING";   // PREPARING | READY | FAILED
        public volatile String stage = "Starting";
        public volatile String error;
        public volatile String intro;
        public volatile List<Question> plan = new ArrayList<>();
        public final List<Turn> turns = new ArrayList<>();
        public Report report;
        public boolean finished() { return !plan.isEmpty() && turns.size() >= plan.size()
                && turns.get(turns.size() - 1).complete(); }
    }

    public static class QuestionResult {
        public int number;
        public String round;
        public String skill;
        public String question;
        public String candidateAnswer;
        public String followUpQuestion;
        public String followUpAnswer;
        public int score;                       // 0-10
        public String standard;                 // Exceeds / Meets / Partially meets / Does not meet the bar
        public Map<String, Integer> rubric;     // accuracy, depth, practical, communication (0-5 each)
        public String feedback;
        public String answerKey;                // model answer
        public List<String> keyPoints = new ArrayList<>();
        public List<String> missed = new ArrayList<>();
        public List<String> commonMistakes = new ArrayList<>();
        public String tip;                      // how to phrase it better in a real interview
        public String sourceTitle;
        public String sourceUrl;
    }

    public record SkillScore(String skill, double score) {}

    public static class Report {
        public int overallScore;        // 0-100
        public String verdict;
        public String summary;
        public List<String> strengths = new ArrayList<>();
        public List<String> improvements = new ArrayList<>();
        public List<SkillScore> skillScores = new ArrayList<>();
        public List<QuestionResult> questions = new ArrayList<>();
        public List<Source> sources = new ArrayList<>();
        public String researchNote;
    }

    // ---- API payloads ----
    public record CreateResponse(String sessionId) {}
    public record PrepareStatus(String status, String stage, String error, int totalQuestions,
                                List<String> techStack, String message, int sourceCount, String researchNote) {}
    public record AnswerRequest(String answer) {}
    public record AnswerResponse(boolean done, boolean followUp, int index, int totalQuestions, String message) {}
}
