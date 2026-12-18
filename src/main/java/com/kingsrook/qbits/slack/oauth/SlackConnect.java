/*
 * Copyright (c) 2021-2025 Kingsrook, LLC
 * SPDX-License-Identifier: Apache-2.0
 */

/*
 * QQQ - Low-code Application Framework for Engineers.
 * Copyright (C) 2021-2025.  Kingsrook, LLC
 * 651 N Broad St Ste 205 # 6917 | Middletown DE 19709 | United States
 * contact@kingsrook.com
 * https://github.com/Kingsrook/
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.kingsrook.qbits.slack.oauth;

import java.io.Serializable;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import com.kingsrook.qbits.slack.SlackQBitConfig;
import com.kingsrook.qbits.slack.metadata.SlackTables;
import com.kingsrook.qbits.slack.permissions.SlackPermissions;
import com.kingsrook.qbits.slack.security.SlackSecrets;
import com.kingsrook.qbits.slack.security.SlackTokenCipher;
import com.kingsrook.qbits.slack.security.SlackTokens;
import com.kingsrook.qbits.slack.support.SlackRuntime;
import com.kingsrook.qbits.slack.support.SlackStore;
import com.kingsrook.qbits.slack.transport.SlackResponse;
import com.kingsrook.qqq.backend.core.context.QContext;
import com.kingsrook.qqq.backend.core.exceptions.QException;
import com.kingsrook.qqq.backend.core.exceptions.QUserFacingException;
import com.kingsrook.qqq.backend.core.model.data.QRecord;
import com.kingsrook.qqq.backend.core.model.metadata.security.RecordSecurityLock;
import com.kingsrook.qqq.backend.core.model.session.QSession;
import com.kingsrook.qqq.backend.core.model.session.QSystemUserSession;
import org.json.JSONObject;

/*******************************************************************************
 ** Session-authorized OAuth lifecycle. Every token write is encrypted and bound
 ** to an existing row. Installation privileges are rechecked at callback time.
 *******************************************************************************/
public final class SlackConnect
{
   public static final String BOT_SCOPES = "chat:write,im:write,channels:read,groups:read,users:read,files:write,files:read";
   public static final String USER_SCOPES = "chat:write,channels:read,groups:read,im:write,files:write,files:read,users:read";

   /*******************************************************************************
    ** Utility class.
    *******************************************************************************/
   private SlackConnect()
   {
   }

   /*******************************************************************************
    ** Start only for the signed-in user, never an automated or system session.
    ** An environment without a public URL or without the Slack app secrets is
    ** refused in words the user can act on, before any state is issued.
    *******************************************************************************/
   public static String startUrl(String userId, String mode) throws QException
   {
      QSession session = session();
      if(!session.getUser().getIdReference().equals(userId) || !session.hasPermission("slack.connect")
         || !("user".equals(mode) || "user+bot".equals(mode)) || "user+bot".equals(mode) && !session.hasPermission("slack.workspace.install"))
      {
         throw (new IllegalArgumentException("Slack connect is not permitted"));
      }
      SlackQBitConfig config = SlackRuntime.config();
      String notSetUp = notSetUp(config);
      if(notSetUp != null)
      {
         throw (new QUserFacingException(notSetUp));
      }
      String redirect = redirectUri(config);
      String state = SlackOAuthState.issue(config, session, userId, tenant(config, session), mode);
      return ("https://slack.com/oauth/v2/authorize?client_id=" + encode(SlackSecrets.get(config, config.getClientIdEnvName()))
         + "&scope=" + encode("user+bot".equals(mode) ? BOT_SCOPES : "") + "&user_scope=" + encode(USER_SCOPES)
         + "&redirect_uri=" + encode(redirect) + "&state=" + encode(state));
   }

   /*******************************************************************************
    ** Complete a one-use state. Errors are fixed codes, never provider text.
    *******************************************************************************/
   public static String callback(String state, String code)
   {
      SlackQBitConfig config = SlackRuntime.config();
      try
      {
         QSession session = session();
         String user = session.getUser().getIdReference();
         String tenant = tenant(config, session);
         SlackOAuthState.State verified = SlackOAuthState.consume(config, session, state, user, tenant);
         if(!session.hasPermission("slack.connect") || "user+bot".equals(verified.mode()) && !session.hasPermission("slack.workspace.install"))
         {
            return ("not_permitted");
         }
         if(code == null || code.isBlank() || code.length() > 4096)
         {
            return ("authorization_denied");
         }
         SlackResponse response = SlackRuntime.client(config).oauthAccess(SlackSecrets.get(config, config.getClientIdEnvName()),
            SlackSecrets.get(config, config.getClientSecretEnvName()), code, redirectUri(config));
         if(!response.isOk())
         {
            return ("exchange_failed");
         }
         save(config, session, verified, response.getJson());
         return (null);
      }
      catch(Exception e)
      {
         return ("connect_failed");
      }
   }

   /*******************************************************************************
    ** Resolve an unambiguous tenant from the host's record locks. Multiple tenant
    ** selections and join-based root locks cannot safely identify an install.
    *******************************************************************************/
   public static String tenant(SlackQBitConfig config, QSession session)
   {
      String tenant = null;
      for(RecordSecurityLock lock : config.getRecordSecurityLocks())
      {
         List<Serializable> values = session.getSecurityKeyValues(lock.getSecurityKeyType());
         if(values == null || values.size() != 1 || values.getFirst() == null || lock.getFieldName() == null)
         {
            throw (new IllegalArgumentException("Select one tenant before connecting Slack"));
         }
         String value = String.valueOf(values.getFirst());
         if(tenant != null && !tenant.equals(value))
         {
            throw (new IllegalArgumentException("Ambiguous Slack tenant"));
         }
         tenant = value;
      }
      return (tenant);
   }

   /*******************************************************************************
    ** Persist identity first, then encrypt credentials with the generated ids.
    ** Synchronization serializes callbacks on this node; database unique keys
    ** remain authoritative across pods and a conflict fails closed.
    *******************************************************************************/
   private static synchronized void save(SlackQBitConfig config, QSession session, SlackOAuthState.State state, JSONObject json) throws QException
   {
      JSONObject team = json.getJSONObject("team");
      JSONObject user = json.getJSONObject("authed_user");
      String teamId = team.getString("id");
      String slackUser = user.getString("id");
      if(teamId.isBlank() || slackUser.isBlank())
      {
         throw (new IllegalArgumentException("Invalid Slack identity"));
      }
      List<QRecord> workspaces = SlackStore.queryAsCurrent(SlackTables.WORKSPACE, SlackStore.equal("teamId", teamId));
      String tenant = state.tenantKey().isEmpty() ? null : state.tenantKey();
      QRecord workspace = workspaces.stream().filter(row -> java.util.Objects.equals(tenant, row.getValueString("tenantKey"))).findFirst().orElse(null);
      if(workspace == null)
      {
         workspace = new QRecord().withValue("teamId", teamId).withValue("teamName", team.optString("name", "Slack"))
            .withValue("tenantKey", tenant).withValue("status", "ACTIVE");
         for(RecordSecurityLock lock : config.getRecordSecurityLocks())
         {
            workspace.withValue(lock.getFieldName(), session.getSecurityKeyValues(lock.getSecurityKeyType()).getFirst());
         }
         workspace = inserted(SlackTables.WORKSPACE, workspace);
      }
      Integer workspaceId = workspace.getValueInteger("id");
      SlackTokenCipher cipher = new SlackTokenCipher(config);
      if("user+bot".equals(state.mode()) && json.has("access_token"))
      {
         String token = json.getString("access_token");
         SlackStore.update(SlackTables.WORKSPACE, new QRecord().withValue("id", workspaceId)
            .withValue("botToken", cipher.encrypt(token, SlackTokens.workspaceBinding(workspaceId, tenant)))
            .withValue("botTokenFingerprint", cipher.fingerprint(token))
            .withValue("botUserId", json.optString("bot_user_id", null)).withValue("botScopes", json.optString("scope", ""))
            .withValue("appId", json.optString("app_id", null)).withValue("installedByUserId", state.userId())
            .withValue("installedAt", SlackRuntime.clock().instant()).withValue("status", "ACTIVE"), null);
      }
      List<QRecord> connections = SlackStore.queryAsCurrent(SlackTables.CONNECTION, SlackStore.equal("workspaceId", workspaceId));
      QRecord connection = connections.stream().filter(row -> state.userId().equals(row.getValueString("userId"))).findFirst().orElse(null);
      if(connection == null)
      {
         connection = inserted(SlackTables.CONNECTION, new QRecord().withValue("workspaceId", workspaceId).withValue("userId", state.userId()).withValue("status", "ACTIVE"));
      }
      Integer id = connection.getValueInteger("id");
      String token = user.optString("access_token", null);
      SlackStore.update(SlackTables.CONNECTION, new QRecord().withValue("id", id).withValue("slackUserId", slackUser)
         .withValue("userScopes", user.optString("scope", "")).withValue("status", "ACTIVE").withValue("revokedAt", null)
         .withValue("userToken", token == null ? null : cipher.encrypt(token, SlackTokens.connectionBinding(id, state.userId())))
         .withValue("userTokenFingerprint", token == null ? null : cipher.fingerprint(token))
         .withValue("connectedAt", SlackRuntime.clock().instant()), null);
   }

   /*******************************************************************************
    ** Never continue token writes after a failed identity insert.
    *******************************************************************************/
   private static QRecord inserted(String table, QRecord row) throws QException
   {
      QRecord saved = SlackStore.insert(table, row, null);
      if(saved.getValueInteger("id") == null || saved.getErrors() != null && !saved.getErrors().isEmpty())
      {
         throw (new QException("Slack identity storage failed"));
      }
      return (saved);
   }

   /*******************************************************************************
    ** Disconnect a visible owned connection (or an admin's tenant-visible one) and
    ** revoke its user token at Slack (auth.revoke).  Slack may have issued the same
    ** user token to every environment that shares the Slack app, so this can end the
    ** connection of that user in the other environments too; disconnectHere is the
    ** local-only alternative.
    *******************************************************************************/
   public static void disconnect(Integer id) throws QException
   {
      permittedConnection(id, "Slack disconnect is not permitted");
      SlackQBitConfig config = SlackRuntime.config();
      if(SlackStore.getWithToken(SlackTables.CONNECTION, id).getValueString("userToken") != null)
      {
         SlackResponse response = SlackRuntime.client(config).authRevoke(SlackTokens.userToken(config, id));
         if(!response.isOk() && !List.of("token_revoked", "invalid_auth").contains(response.getError()))
         {
            throw (new QException("Slack revocation failed"));
         }
      }
      clearConnection(id, "REVOKED");
   }

   /*******************************************************************************
    ** Disconnect here only: forget this environment's copy of the user token and mark
    ** the connection DISCONNECTED, without calling Slack.  Other environments that
    ** share the Slack app keep their connections; the token itself stays valid at
    ** Slack until it is revoked there or the user removes the app.
    *******************************************************************************/
   public static void disconnectHere(Integer id) throws QException
   {
      permittedConnection(id, "Slack disconnect is not permitted");
      clearConnection(id, "DISCONNECTED");
   }

   /*******************************************************************************
    ** A visible connection the session may disconnect: its own, or any for an admin.
    *******************************************************************************/
   private static QRecord permittedConnection(Integer id, String refusal) throws QException
   {
      QSession session = session();
      QRecord row = visible(SlackTables.CONNECTION, id);
      if(!session.hasPermission("slack.admin") && (!session.hasPermission("slack.connect") || !session.getUser().getIdReference().equals(row.getValueString("userId"))))
      {
         throw (new QException(refusal));
      }
      return (row);
   }

   /*******************************************************************************
    ** Drop the stored user token of a connection and set its status.
    *******************************************************************************/
   private static void clearConnection(Integer id, String status) throws QException
   {
      SlackStore.update(SlackTables.CONNECTION, new QRecord().withValue("id", id).withValue("status", status)
         .withValue("userToken", null).withValue("userTokenFingerprint", null).withValue("revokedAt", SlackRuntime.clock().instant()), null);
   }

   /*******************************************************************************
    ** Forget this installation here: delete this environment's stored bot token and the
    ** user tokens of the workspace's connections, and mark them FORGOTTEN and
    ** DISCONNECTED.  Slack is not called, so the Slack app stays installed in the Slack
    ** workspace and every other environment that shares it keeps working.  Within the
    ** administrator's visible tenant.
    *******************************************************************************/
   public static void forget(Integer id) throws QException
   {
      if(!session().hasPermission("slack.admin"))
      {
         throw (new QException("Forgetting a Slack installation is not permitted"));
      }
      visible(SlackTables.WORKSPACE, id);
      forgetLocally(id, "FORGOTTEN");
   }

   /*******************************************************************************
    ** Remove the Slack app from the Slack workspace (apps.uninstall).  That ends the
    ** app for EVERY environment and application that uses this Slack app, not just this
    ** one, so it is gated three ways: the host must have opted in
    ** (allowWorkspaceUninstall), the session needs slack.workspace.uninstall (slack.admin
    ** is not enough), and the caller must type the workspace's name (or Slack team id).
    ** For this environment alone use forget.  Within the administrator's visible tenant.
    *******************************************************************************/
   public static void uninstall(Integer id, String confirmation) throws QException
   {
      SlackQBitConfig config = SlackRuntime.config();
      if(!Boolean.TRUE.equals(config.getAllowWorkspaceUninstall()))
      {
         throw (new QException("Uninstalling the Slack app from the Slack workspace is turned off in this environment, because it would end Slack for every environment that shares the app. Use Forget installation here, or have the environment that owns the Slack app turn it on."));
      }
      if(!session().hasPermission(SlackPermissions.UNINSTALL))
      {
         throw (new QException("Slack uninstall is not permitted"));
      }
      QRecord workspace = visible(SlackTables.WORKSPACE, id);
      if(!confirms(workspace, confirmation))
      {
         throw (new QException("To uninstall, type the workspace name exactly: " + expectedConfirmation(workspace)));
      }
      SlackResponse response = SlackRuntime.client(config).appsUninstall(SlackTokens.botToken(config, id),
         SlackSecrets.get(config, config.getClientIdEnvName()), SlackSecrets.get(config, config.getClientSecretEnvName()));
      if(!response.isOk())
      {
         throw (new QException("Slack uninstall failed"));
      }
      forgetLocally(id, "UNINSTALLED");
   }

   /*******************************************************************************
    ** What a caller types to confirm an uninstall: the workspace name, or its Slack
    ** team id when it has no name.
    *******************************************************************************/
   public static String expectedConfirmation(QRecord workspace)
   {
      String name = workspace.getValueString("teamName");
      return (name == null || name.isBlank() ? workspace.getValueString("teamId") : name);
   }

   /*******************************************************************************
    ** Whether the typed text names the workspace (exactly, ignoring surrounding space;
    ** the team id is accepted too).
    *******************************************************************************/
   public static boolean confirms(QRecord workspace, String confirmation)
   {
      if(confirmation == null || confirmation.isBlank())
      {
         return (false);
      }
      String typed = confirmation.trim();
      return (typed.equals(expectedConfirmation(workspace)) || typed.equals(workspace.getValueString("teamId")));
   }

   /*******************************************************************************
    ** Delete the bot token of a workspace row and the user tokens of its connections,
    ** here only.
    *******************************************************************************/
   private static void forgetLocally(Integer id, String status) throws QException
   {
      SlackStore.update(SlackTables.WORKSPACE, new QRecord().withValue("id", id).withValue("status", status)
         .withValue("botToken", null).withValue("botTokenFingerprint", null), null);
      for(QRecord connection : SlackStore.query(SlackTables.CONNECTION, SlackStore.equal("workspaceId", id)))
      {
         clearConnection(connection.getValueInteger("id"), "FORGOTTEN".equals(status) ? "DISCONNECTED" : "REVOKED");
      }
      SlackRuntime.membership().clear();
   }

   /*******************************************************************************
    ** Read through normal record locks before any privileged operation.
    *******************************************************************************/
   public static QRecord visible(String table, Integer id) throws QException
   {
      List<QRecord> rows = SlackStore.queryAsCurrent(table, SlackStore.equal("id", id));
      if(rows.size() != 1)
      {
         throw (new QException("Slack record is unavailable"));
      }
      return (rows.getFirst());
   }

   /*******************************************************************************
    ** Require a real signed-in user.
    *******************************************************************************/
   private static QSession session()
   {
      QSession session = QContext.getQSession();
      if(session == null || session instanceof QSystemUserSession || session.getUser() == null || session.getUser().getIdReference() == null)
      {
         throw (new IllegalArgumentException("Sign in to connect Slack"));
      }
      return (session);
   }

   /*******************************************************************************
    ** Why Slack cannot be connected in this environment, or null when it can.
    ** Connecting needs two things from the host: the public URL Slack sends the
    ** browser back to, and the Slack app secrets (client id, client secret and
    ** token key). The sentence says which is missing and names the environment
    ** variables, never a value.
    *******************************************************************************/
   public static String notSetUp(SlackQBitConfig config)
   {
      boolean noUrl = config.getPublicBaseUrl() == null || config.getPublicBaseUrl().isBlank();
      List<String> secrets = Stream.of(config.getClientIdEnvName(), config.getClientSecretEnvName(), config.getTokenKeyEnvName())
         .filter(name -> !present(config, name)).toList();
      if(!noUrl && secrets.isEmpty())
      {
         return (null);
      }
      String missing = noUrl && !secrets.isEmpty() ? "the public URL and the Slack app secrets are not configured"
         : noUrl ? "the public URL is not configured" : "the Slack app secrets are not configured";
      return ("Slack is not set up in this environment: " + missing
         + (secrets.isEmpty() ? "." : " (missing " + String.join(", ", secrets) + ")."));
   }

   /*******************************************************************************
    ** True when a named secret resolves to a value. The value is not kept.
    *******************************************************************************/
   private static boolean present(SlackQBitConfig config, String name)
   {
      try
      {
         SlackSecrets.get(config, name);
         return (true);
      }
      catch(IllegalArgumentException e)
      {
         return (false);
      }
   }

   /*******************************************************************************
    ** The exact redirect URI shared by start and exchange.
    *******************************************************************************/
   private static String redirectUri(SlackQBitConfig config)
   {
      if(config.getPublicBaseUrl() == null || config.getPublicBaseUrl().isBlank())
      {
         throw (new IllegalArgumentException("Slack is not set up in this environment: the public URL is not configured."));
      }
      return (config.getPublicBaseUrl().replaceAll("/+$", "") + config.getOauthCallbackPath());
   }

   /*******************************************************************************
    ** Encode one query parameter.
    *******************************************************************************/
   private static String encode(String value)
   {
      return (URLEncoder.encode(value, StandardCharsets.UTF_8));
   }
}
