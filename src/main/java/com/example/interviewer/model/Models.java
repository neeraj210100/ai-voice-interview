package com.example.interviewer.model;

import java.util.ArrayList;
import java.util.List;

public final class Models {
    private Models() {}

    /** One planned question with a private answer key (revealed only in the report). */
    public static class Question {
        public String question;
        public String topic;
        public String round;            // e.g. "Core Tech", "Project Deep-Dive", "Scenario"
        public String skill;            // tech from the resume this question targets
        public String followUp;         // live probing question (may be null)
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
        public String candidateName = "Candidate";
        public String experienceLevel = "";
        public List<String> techStack = new ArrayList<>();
        public List<Question> plan = new ArrayList<>();
        public List<Turn> turns = new ArrayList<>();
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
        public int score;               // 0-10
        public String feedback;
        public String answerKey;        // ideal answer
        public List<String> keyPoints = new ArrayList<>();
        public List<String> missed = new ArrayList<>();
    }

    public static class Report {
        public int overallScore;        // 0-100
        public String verdict;
        public String summary;
        public List<String> strengths = new ArrayList<>();
        public List<String> improvements = new ArrayList<>();
        public List<QuestionResult> questions = new ArrayList<>();
    }

    // ---- API payloads ----
    public record StartResponse(String sessionId, int totalQuestions, int index, String message, List<String> techStack) {}
    public record AnswerRequest(String answer) {}
    public record AnswerResponse(boolean done, boolean followUp, int index, int totalQuestions, String message) {}
}
