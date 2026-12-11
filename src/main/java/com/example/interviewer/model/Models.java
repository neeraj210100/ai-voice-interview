package com.example.interviewer.model;

import java.util.ArrayList;
import java.util.List;

public final class Models {
    private Models() {}

    /** One planned question with a private answer key (revealed only in the report). */
    public static class Question {
        public String question;
        public String topic;
        public String idealAnswer;
        public List<String> keyPoints = new ArrayList<>();
    }

    public static class Turn {
        public Question question;
        public String candidateAnswer;
    }

    public static class Session {
        public String id;
        public String role;
        public String difficulty;
        public String resumeText;
        public String candidateName = "Candidate";
        public List<Question> plan = new ArrayList<>();
        public List<Turn> turns = new ArrayList<>();
        public Report report;
        public boolean finished() { return turns.size() >= plan.size() && plan.size() > 0
                && turns.get(turns.size() - 1).candidateAnswer != null; }
    }

    public static class QuestionResult {
        public int number;
        public String question;
        public String candidateAnswer;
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
    public record StartResponse(String sessionId, int totalQuestions, int index, String message) {}
    public record AnswerRequest(String answer) {}
    public record AnswerResponse(boolean done, int index, int totalQuestions, String message) {}
}
