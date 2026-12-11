# AI Voice Interviewer (Spring Boot)

Upload a resume → AI interviewer calls you in the browser by voice → get a scored report with feedback and an answer key.
Nothing is stored on disk; sessions live in memory and vanish on restart.

## Run
```bash
export ANTHROPIC_API_KEY=sk-ant-...      # optional; without it the app runs in DEMO mode
mvn spring-boot:run                      # Java 17+, Maven 3.9+
# open http://localhost:8080 in Chrome or Edge
```

## How it works
| Step | Where |
|------|-------|
| Resume text extraction (PDF/DOCX/TXT, in memory) | `ResumeParser` |
| Tailored questions + hidden answer key | `InterviewService.planWithAi` (Claude) |
| Voice: speaking and listening | Browser Web Speech API (`SpeechSynthesis` + `SpeechRecognition`) in `static/index.html` |
| Adaptive spoken reaction between questions | `InterviewService.acknowledge` |
| Scoring, feedback, answer key, strengths/improvements | `InterviewService.evaluateWithAi` |

## API
- `POST /api/interviews` (multipart: `resume`, `role`, `difficulty`, `questions`) → `{sessionId, message}`
- `POST /api/interviews/{id}/answer` `{answer}` → next spoken message, or `done:true`
- `GET  /api/interviews/{id}/report` → score, verdict, per-question feedback and answer key
- `GET  /api/status` → `{aiEnabled}`

## Notes
- Voice recognition needs Chrome/Edge and mic permission (localhost counts as secure). Typed answers work as a fallback.
- Config: `ANTHROPIC_MODEL` (default `claude-sonnet-5-5`) in `application.properties`.
- Demo mode (no key) uses canned questions and a word-count score, only to exercise the flow.
