# Repository instructions

- Inspect existing code before implementing changes and preserve existing user work.
- Make the smallest correct patch; do not rewrite unrelated files or duplicate functionality.
- Keep package-by-feature boundaries verifiable with Spring Modulith.
- Use Java 21, Spring Boot 3, PostgreSQL and Flyway for the gateway foundation.
- Keep secrets outside the repository and configure them through environment variables.
- Before staging changes, inspect `git status` and keep generated files, local environment files, and secrets out of Git. Add narrow `.gitignore` rules when needed; do not ignore project documentation with a broad pattern.
- Add meaningful automated tests with the implementation. Do not weaken tests to make builds pass.
- Do not label placeholders or illustrative behavior as complete functionality.
- Run relevant checks after changes, then inspect `git diff`, `git diff --stat`, and `git diff --check`.
- Use short, specific commit messages with a type prefix: `feat` (feature), `fix` (bug), `docs` (documentation), `test` (tests), `refactor` (behavior-preserving code change), `perf` (performance), `build` (build or dependencies), `ci` (automation), `chore` (maintenance), or `revert` (undo a commit). Use `update` only when no more precise prefix fits. For example: `feat: add policy rules`, `fix: reject invalid policy`, or `docs: explain policy setup`.
- Explain unusually large changes and report environment limits honestly.
- Implement only the current approved roadmap stage; stop for review before the next stage.
