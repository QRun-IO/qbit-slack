# Changelog

All notable changes to this project are documented in this file.
The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and this project
adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

### Changed
- Build 0.1.0-RC.10 locally against QQQ 4.3.0-RC.1 with `qbit-build-parent` 3.0.0-RC.1 and verify-only Gitea checks.
- Use the project logger for the demo startup URL and validate the test time zone with `ZoneId`.
- **Removing Slack from one environment no longer takes it away from the others that share the Slack app (#36).** Uninstall used to call `apps.uninstall`, which removes the app from the Slack workspace for every environment and application that installed it; Disconnect calls `auth.revoke`, which can end the same user token elsewhere. Now:
  - **Forget installation here** (`slack_forget`, administration permission) deletes this environment's bot token and the user tokens of its connections and marks them FORGOTTEN and DISCONNECTED. It never calls Slack.
  - **Disconnect here only** (`slack_disconnect_here`, also a row action in the user's Slack preferences) deletes this environment's copy of the user token and marks the connection DISCONNECTED, without `auth.revoke`. **Disconnect** is now labeled **Disconnect and revoke at Slack**, and its confirmation says that other environments sharing the app can be affected.
  - **Uninstall from Slack (all environments)** (`slack_uninstall`) is opt-in and gated three ways: the host sets `SlackQBitConfig.withAllowWorkspaceUninstall(true)` (default `false`, so only the environment that owns the Slack app should turn it on); the session needs the new permission `slack.workspace.uninstall` (`slack.admin` alone is no longer enough); and the user types the workspace name (or Slack team id) on a first screen, after a Review that says it removes the app for every environment. A refusal never reaches Slack. After an uninstall the workspace's connections are cleared locally too.
  - New statuses: workspace `FORGOTTEN`, connection `DISCONNECTED`. Everything that is not `ACTIVE` is already treated as unusable.
- `SlackDeliveryDestination` now implements the QQQ 4.1 core delivery SPI (`com.kingsrook.qqq.backend.core.delivery`, qqq#1205) and the producer registers it as `slack` in the core `DeliveryDestinationsMetaData` registry; the stand-in SPI copy is removed.
- `SlackPayloadGuard` uses core `ClassifiedValues` for field classification and `ClassifiedValueTokens.changed()` for tokenized restricted values (qqq#1142), replacing its stand-in logic.

### Fixed
- **Install for my organization** and **Connect Slack** on the Connections table ended on an empty screen with only a Return button: the screen declared a view field but no component, and a frontend step shows only its components. The screen is now an HTML component with one sentence about what happens, a **Continue to Slack** link to the consent page (same tab) and the link's lifetime (10 minutes, `SlackOAuthState.LIFETIME_SECONDS`).
- After Slack, the callback redirected to `/preferences?section=slack`, which the host UI does not serve. It now returns to `/app/preferences?section=slack` with `&result=connected` or `&error=<code>`.
- Connecting in an environment without the public URL or the Slack app secrets failed with `IllegalArgumentException (Slack public URL is required)` or `Slack secret unavailable`. It is now refused with a user-facing message: "Slack is not set up in this environment", which of the two is missing, and the names of the missing environment variables, never a value.
- QBit metadata now reports the Maven artifact version, including release versions, from a filtered properties resource.

### Added
- Complete host-neutral in-app help bundle with live labels and core `HelpBundleAssertions` coverage; registered through QQQ 4.1.0-RC.7 `HelpBundles`, replacing the temporary loader.
- "Check channels" action on Registered Channels; readiness now writes the channel's Slack name, private, bot is member, archived, purpose and checked time back to the row.
- User group `handle` is resolved from `usergroups.list` during readiness (optional `usergroups:read` scope) and used in the mention (`<!subteam^ID|@handle>`).
- `SlackTablesGuardrailTest`: every table is used at runtime, seeded or listed as starting empty, and has help.
- Design (`docs/DESIGN.md`) and the Slack app manifest (`docs/slack-app-manifest.yaml`).
- Repository scaffold per the QRun qbit repository standard: `SlackQBitProducer` and `SlackQBitConfig`.
