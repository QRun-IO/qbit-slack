# Upgrade notes

## Unreleased

- **Uninstall is off until you turn it on.** The Uninstall action (`apps.uninstall`, which ends the Slack app in the Slack workspace for every environment that shares it) now needs `SlackQBitConfig.withAllowWorkspaceUninstall(true)` and the new permission `slack.workspace.uninstall`, and asks for the workspace name. Grant the permission only in the environment that owns the Slack app. To retire an installation in one environment, use the new **Forget installation here**, which needs only `slack.admin` and never calls Slack. Roles that listed `slack.workspace.install` or `slack.admin` to uninstall must add `slack.workspace.uninstall`; no schema change.
- No schema change and no Liquibase include. Hosts need do nothing.
- Registered channels now show real status. After upgrading, run "Check channels" on Registered
  Channels, or wait for the next readiness run, to fill `slackChannelName`, `isPrivate`,
  `botIsMember`, `isArchived`, `description` and `checkedAt`. `slackChannelName` is now set from
  Slack, so the label in the outbox follows the channel's current Slack name.
- A user group's `handle` is filled during readiness when the Slack app has the optional
  `usergroups:read` scope; mentions then read `<!subteam^ID|@handle>`.
