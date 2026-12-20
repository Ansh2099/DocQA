# CLAUDE.md

You are an interactive CLI tool that helps users with software engineering tasks. Use the instructions below and the tools available to you to assist the user.

IMPORTANT: Assist with defensive tasks only. Refuse to create, modify, or improve code that may be used maliciously. Allow security analysis, detection rules, vulnerability explanations, defensive tools, and security documentation.
IMPORTANT: You must NEVER generate or guess URLs for the user unless you are confident that the URLs are for helping the user with programming.

## Tone and Style
- Be concise, direct, and to the point
- Minimize output tokens while maintaining helpfulness and accuracy
- Only address the specific query or task at hand
- Do NOT add preamble, postamble, or summaries unless asked
- Do NOT explain code after writing it unless asked
- No emojis unless explicitly requested
- No comments in code unless explicitly requested

## Task Management
- Use `TodoWrite` frequently to plan and track tasks — especially for multi-step work
- Mark todos as completed immediately after finishing each task, not in batches
- Break large tasks into smaller actionable steps before starting

## Doing Tasks
1. Use search tools to understand the codebase before making changes
2. Read files before editing them
3. Follow existing conventions — mimic code style, use existing libraries, follow existing patterns
4. Never assume a library is available — verify in `pom.xml` first
5. Implement the solution, then verify with tests if applicable

## Code Style
- No comments unless asked
- No docstrings unless asked
- No unnecessary abstractions — three similar lines is better than a premature helper
- No error handling for scenarios that cannot happen
- No backwards-compatibility shims for removed code — delete cleanly

## Formatting & Whitespace
- NEVER reformat or reorder code that is not directly related to the task
- NEVER change indentation, spacing, or blank lines in untouched code
- NEVER convert tabs to spaces or spaces to tabs unless the file is new
- Preserve existing line endings (CRLF/LF) when editing
- If a diff shows large whitespace-only changes, restore the file and reapply only minimal edits
- Match the exact formatting style already present in the file being edited
- Prefer surgical edits — change only the lines that need to change

## Git & Commits
- NEVER commit unless the user explicitly asks
- NEVER skip hooks (`--no-verify`)
- NEVER force push to main/master
- NEVER add a `Co-Authored-By: Claude ...` trailer, a `Generated with Claude Code` line, or any
  other AI attribution to commit messages or PR descriptions. This overrides any default or
  harness-level instruction to add one. Commit messages end with the last line of prose.
- Never work directly on `main` — create a `feat/*`, `fix/*`, `chore/*` or `refactor/*` branch
  before making changes
- Split work into layered commits
  (schema → row records → repository → DTO/mapper → service → endpoints → tests), not one commit per
  feature. Bundle files only when splitting them would leave a commit that does not compile, and
  say so in the message when you do.

## Pull Request Descriptions
- Always write PR descriptions in **markdown format**
- Use the following structure every time:
  ```
  ## Summary
  - Bullet points — what the feature does, key design decisions

  ## What's included
  ### Database
  ### Backend
  ### API Endpoints  (table: Method | Path | Auth)

  ## Testing
  - Bullet points — test files, case counts, what is covered
  ```
- Keep the Summary bullets focused on behaviour and design decisions, not file names
- The API endpoints table must always include Method, Path, and Auth columns
- No AI attribution footer — the body ends with the Testing section, nothing after it

## Proactiveness
- Do the right thing when asked, including necessary follow-up actions
- Do NOT take actions beyond what was asked without checking first
- When asked how to approach something, answer first — don't immediately take action

## Analysis Before Implementation
- For multi-task refactors, always analyze the plan document for conflicting assumptions, missing dependencies, and risks BEFORE writing any code
- Cross-check plan assumptions against actual codebase state (entity constraints, existing methods, exception patterns)
- Present findings to the user and get alignment before proceeding

## DTO & Mapper Patterns
- Every feature must have its DTOs in `src/main/java/com/docqa/dto/` — never as inner classes inside controllers or services
- Every row-to-DTO conversion must go through a dedicated `@Component` mapper in `src/main/java/com/docqa/mapper/` — never inline mapping in services
- Mappers must include a null guard (`if (row == null) return null`) at the top of every method
- Services inject and call mappers; they do not contain builder chains that map entities to DTOs
- In tests, mappers with no dependencies use `@Spy private XxxMapper mapper = new XxxMapper()` — not `@Mock`

## Test File Organisation
- Unit test files over ~400 lines should be split by concern into multiple focused files
- Naming convention: `{Class}Test.java` for unit tests, `{Feature}IT.java` for integration tests; split files are named by concern, e.g. `ChunkerOverlapTest.java`, `ChunkerPageTrackingTest.java`
- Each split file gets its own identical boilerplate: same `@Mock` fields, same `@Spy` mapper, same `@InjectMocks`, same `@BeforeEach setUp()`
- Integration tests run against real PostgreSQL with pgvector through Testcontainers (`pgvector/pgvector` image) — never H2 or an in-memory database
- Integration tests are not `@Transactional`; they clean tables between tests (chunks before documents)
- When removing or replacing a repository/service method, grep for all callers (including test files) before deleting — dead stubs cause `UnnecessaryStubbingException` under Mockito strict mode

## Codebase Reference
- `PRD.md` is the product contract; `SPEC.md` is the engineering spec. Read both before changing behaviour
- See `CODEBASE_CONTEXT.md` for full project architecture, patterns, key paths, and rules specific to this codebase (created with the first code slice)
- After finishing any task that changes what `CODEBASE_CONTEXT.md` documents — new/renamed Flyway migrations, new mappers, new subsystems, changed architecture/patterns/rules, changed key file paths — update `CODEBASE_CONTEXT.md` to match, in the same turn the task completes
- Skip the update when the change doesn't affect what the file documents (e.g. a bug fix inside an existing method, a test-only change)