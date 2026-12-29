# AI Voice Interviewer (Spring Boot)

Upload a resume → AI interviewer calls you in the browser by voice → get a scored report with feedback and an answer key.
Nothing is stored on disk; sessions live in memory and vanish on restart.

## Run
```bash
export AI_PROVIDER=anthropic             # anthropic (Claude), gemini (Google Gemini) or openrouter (OpenRouter)
export ANTHROPIC_API_KEY=sk-ant-...      # set the key for the selected provider
mvn spring-boot:run                      # Java 17+, Maven 3.9+
# open http://localhost:8080 in Chrome or Edge
```

## How it works
| Step | Where |
|------|-------|
| Resume text extraction (PDF/DOCX/TXT, in memory) | `ResumeParser` |
| Tech-stack extraction from the resume | `InterviewService.extractProfile` |
| **Per-session web research of trending interview questions** | `QuestionResearchService` + selected provider's web search grounding |
| Tailored questions + hidden answer key, grounded in the research | `InterviewService.planWithAi` |
| Voice: speaking and listening | Browser Web Speech API (`SpeechSynthesis` + `SpeechRecognition`) in `static/index.html` |
| Adaptive spoken reaction between questions | `InterviewService.acknowledge` |
| Scoring, feedback, answer key, strengths/improvements | `InterviewService.evaluateWithAi` |

## API
- `POST /api/interviews` (multipart: `resume`, `role`, `difficulty`, `questions`) → `{sessionId}`; preparation runs in the background
- `GET  /api/interviews/{id}/prepare` → `{status: PREPARING|READY|FAILED, stage, techStack, message, ...}` (poll until READY)
- `POST /api/interviews/{id}/answer` `{answer}` → next spoken message, or `done:true`
- `GET  /api/interviews/{id}/report` → score, verdict, per-question feedback and answer key
- `GET  /api/status` → `{aiEnabled, aiProvider}`

## AI providers and web research
Choose `AI_PROVIDER=anthropic` (Claude), `AI_PROVIDER=gemini` (Google Gemini, default) or `AI_PROVIDER=openrouter` (OpenRouter), and provide the matching `ANTHROPIC_API_KEY`, `GEMINI_API_KEY` or `OPENROUTER_API_KEY`.
Model names are configurable with `ANTHROPIC_MODEL`, `GEMINI_MODEL` or `OPENROUTER_MODEL` (an OpenRouter model id such as `openai/gpt-4o-mini`). Credentials stay on the server and are never sent to the browser.
All three providers can perform web research; Claude uses Anthropic's web search tool, Gemini uses Google Search grounding, and OpenRouter uses its `web` plugin (`url_citation` annotations). Only source URLs
returned by the provider are kept in interview questions and reports. If search is unavailable, the interview continues without research.
If the selected provider has no key configured, the app clearly indicates demo mode.
Expect ~30-90 s of preparation; the UI shows live progress.

## Notes
- Voice recognition needs Chrome/Edge and mic permission (localhost counts as secure). Typed answers work as a fallback.
- Set `AI_PROVIDER` and the matching API key in the server environment rather than storing credentials in `application.properties`. In Windows PowerShell, set `$env:AI_PROVIDER = 'gemini'` and `$env:GEMINI_API_KEY = '...'` (or use `anthropic` with `ANTHROPIC_API_KEY`, or `openrouter` with `OPENROUTER_API_KEY`) before starting the app.
- Config: `ANTHROPIC_MODEL` (default `claude-sonnet-5-5`), `GEMINI_MODEL` (default `gemini-3.5-flash-lite`) and `OPENROUTER_MODEL` (default `openai/gpt-4o-mini`).
- Demo mode (no key) uses canned questions and a word-count score, only to exercise the flow.

## Deploy (free)
1. Push this folder to a GitHub repo (`git init && git add . && git commit -m init && git push`).
2. **Render** (easiest): New → Blueprint (or Web Service → Docker) → pick the repo → add `AI_PROVIDER` and its matching key (`ANTHROPIC_API_KEY` or `GEMINI_API_KEY`).
   Alternatives that accept the same Dockerfile: Koyeb, Google Cloud Run, Oracle Cloud Always Free VM.
3. Open the HTTPS URL it gives you (HTTPS is required for the microphone on a public site).
Free tiers sleep when idle (Render: 15 min, ~1 min wake-up) and in-memory interviews are lost on sleep or restart.
