package com.example.interviewer.web;

import com.example.interviewer.model.Models.*;
import com.example.interviewer.service.InterviewService;
import com.example.interviewer.service.ResumeParser;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.Map;
import java.util.NoSuchElementException;

@RestController
@RequestMapping("/api")
public class InterviewController {

    private final InterviewService service;
    private final ResumeParser parser;

    public InterviewController(InterviewService service, ResumeParser parser) {
        this.service = service;
        this.parser = parser;
    }

    @GetMapping("/status")
    public Map<String, Object> status() {
        return Map.of("aiEnabled", service.aiEnabled(), "aiProvider", service.aiProvider());
    }

    @PostMapping(value = "/interviews", consumes = "multipart/form-data")
    public CreateResponse start(@RequestParam("resume") MultipartFile resume,
                                @RequestParam(defaultValue = "Software Engineer") String role,
                                @RequestParam(defaultValue = "Intermediate") String difficulty,
                                @RequestParam(defaultValue = "6") int questions) throws Exception {
        String text = parser.parse(resume);
        return new CreateResponse(service.create(text, role, difficulty, questions));
    }

    /** Polled by the browser while the interview is being prepared (resume analysis, web research, planning). */
    @GetMapping("/interviews/{id}/prepare")
    public PrepareStatus prepare(@PathVariable String id) { return service.prepareStatus(id); }

    @PostMapping("/interviews/{id}/answer")
    public AnswerResponse answer(@PathVariable String id, @RequestBody AnswerRequest req) {
        return service.answer(id, req.answer());
    }

    @GetMapping("/interviews/{id}/report")
    public Report report(@PathVariable String id) { return service.report(id); }

    @ExceptionHandler({IllegalArgumentException.class, IllegalStateException.class})
    public ResponseEntity<Map<String, String>> bad(RuntimeException e) {
        return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
    }

    @ExceptionHandler(NoSuchElementException.class)
    public ResponseEntity<Map<String, String>> notFound(NoSuchElementException e) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("error", e.getMessage()));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, String>> other(Exception e) {
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(Map.of("error", "Server error: " + e.getMessage()));
    }
}
