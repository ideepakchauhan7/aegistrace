# Hosted email and password sign-in

New hosted users request a six-digit code by email, then submit that code with a name and password. The code expires after ten minutes and is limited to five attempts. A successful signup creates a private workspace and logs the user in. Passwords and verification codes are stored as BCrypt hashes. Five failed password logins lock that email's password login for 15 minutes. A successful password reset clears the login lock.

## SMTP configuration

Configure these environment variables on the gateway. Keep the SMTP password in an Azure Container App secret and reference it from the environment.

| Variable | Purpose |
| --- | --- |
| `AEGISTRACE_SMTP_HOST` | SMTP hostname |
| `AEGISTRACE_SMTP_PORT` | SMTP port |
| `AEGISTRACE_SMTP_USERNAME` | SMTP username |
| `AEGISTRACE_SMTP_PASSWORD` | SMTP password or provider API credential |
| `AEGISTRACE_SMTP_AUTH` | `true` when the provider requires SMTP authentication |
| `AEGISTRACE_SMTP_STARTTLS` | `true` when the provider requires STARTTLS |
| `AEGISTRACE_MAIL_FROM` | Verified sender address |

For Compose, set these values in the ignored `.env` file. For Azure Container Apps, store the SMTP password as a Container App secret and reference it from the gateway container's environment. Follow the [deployment guide](../deploy/README.md) to release and verify the gateway. Do not put mail credentials in Git or chat.

## User flow

Open Sign in, choose **Sign up**, enter name, email, and password, then request the verification code. Enter the code and create the account. Later sign-ins use email and password. If you forget the password, choose **Forgot password?**, request a new six-digit code, and set a new password. Reset codes expire after ten minutes and allow five attempts. A successful reset invalidates earlier browser sessions. For privacy, the request returns the same response even when the email has no password account.

After sign-in, open Console and generate an **AGENT** credential. Copy it immediately, set it as `AEGISTRACE_TOKEN` in the agent process, connect the MCP endpoint shown in Console, register tool servers, and publish an allow policy.
