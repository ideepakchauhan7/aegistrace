# Repository instructions

- Inspect existing code before implementing changes and preserve existing user work.
- Make the smallest correct patch; do not rewrite unrelated files or duplicate functionality.
- Keep package-by-feature boundaries verifiable with Spring Modulith.
- Use Java 21, Spring Boot 3, PostgreSQL and Flyway for the gateway foundation.
- Keep secrets outside the repository and configure them through environment variables.
- Add meaningful automated tests with the implementation. Do not weaken tests to make builds pass.
- Do not label placeholders or illustrative behavior as complete functionality.
- Run relevant checks after changes, then inspect `git diff`, `git diff --stat`, and `git diff --check`.
- Explain unusually large changes and report environment limits honestly.
- Implement only the current approved roadmap stage; stop for review before the next stage.
