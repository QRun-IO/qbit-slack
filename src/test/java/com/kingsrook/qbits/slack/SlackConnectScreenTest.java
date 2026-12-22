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

package com.kingsrook.qbits.slack;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import com.kingsrook.qbits.slack.oauth.SlackConnect;
import com.kingsrook.qbits.slack.oauth.SlackOAuthRouteProvider;
import com.kingsrook.qbits.slack.oauth.SlackOAuthState;
import com.kingsrook.qbits.slack.permissions.SlackPermissions;
import com.kingsrook.qbits.slack.processes.SlackProcesses;
import com.kingsrook.qqq.backend.core.actions.preferences.UserPreferencesAction;
import com.kingsrook.qqq.backend.core.actions.processes.RunProcessAction;
import com.kingsrook.qqq.backend.core.exceptions.QUserFacingException;
import com.kingsrook.qqq.backend.core.model.actions.processes.RunBackendStepInput;
import com.kingsrook.qqq.backend.core.model.actions.processes.RunBackendStepOutput;
import com.kingsrook.qqq.backend.core.model.actions.processes.RunProcessInput;
import com.kingsrook.qqq.backend.core.model.actions.processes.RunProcessOutput;
import com.kingsrook.qqq.backend.core.model.metadata.processes.QComponentType;
import com.kingsrook.qqq.backend.core.model.metadata.processes.QFrontendComponentMetaData;
import com.kingsrook.qqq.backend.core.model.metadata.processes.QFrontendStepMetaData;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/*******************************************************************************
 ** What a person sees when they start a Slack connection: a link to follow on
 ** the process screen, an address-only answer the Preferences panel can send
 ** the browser to, a landing page that exists, and a plain refusal when Slack
 ** is not set up in the environment.
 *******************************************************************************/
class SlackConnectScreenTest
{
   private static final String CLIENT_ID_CANARY = "client-id-canary-value";

   /*******************************************************************************
    ** A configured environment: a public URL and every Slack app secret.
    *******************************************************************************/
   private static SlackTestEnv configured() throws Exception
   {
      return (SlackTestEnv.create(false, c -> c.withPublicBaseUrl("https://example.test")
         .withSecretResolver(name -> "SLACK_TOKEN_KEY".equals(name) ? SlackTokenCipherTest.KEY_ONE : "fake-application-secret")));
   }

   /*******************************************************************************
    ** Connect and Install each end on a screen with content. A frontend step
    ** shows only its declared components, so a step without one is an empty
    ** screen with a Return button.
    *******************************************************************************/
   @Test
   void connectAndInstallScreensDeclareWhatTheyShow() throws Exception
   {
      try(SlackTestEnv env = configured())
      {
         for(String name : List.of(SlackProcesses.CONNECT, SlackProcesses.INSTALL))
         {
            List<QFrontendStepMetaData> screens = env.instance().getProcess(name).getStepList().stream()
               .filter(QFrontendStepMetaData.class::isInstance).map(QFrontendStepMetaData.class::cast).toList();
            assertThat(screens).as(name).hasSize(1);
            assertThat(screens.getFirst().getName()).isEqualTo(SlackProcesses.CONTINUE_STEP);
            assertThat(screens.getFirst().getLabel()).isEqualTo("Continue to Slack");
            assertThat(screens.getFirst().getComponents()).as(name + " screen components").isNotEmpty()
               .extracting(QFrontendComponentMetaData::getType).containsExactly(QComponentType.HTML);
         }
      }
   }

   /*******************************************************************************
    ** The screen's HTML is a sentence, a link named Continue to Slack whose
    ** target is the authorize address, and the lifetime of the link read from
    ** the state. The address is in the link target only, never text to copy.
    *******************************************************************************/
   @Test
   void theScreenLinksToSlackAndSaysWhenTheLinkExpires() throws Exception
   {
      try(SlackTestEnv env = configured())
      {
         env.asOwner("alice").withPermissions(SlackPermissions.CONNECT, SlackPermissions.INSTALL);
         RunBackendStepOutput connect = new RunBackendStepOutput();
         new SlackProcesses.ConnectStep().run(new RunBackendStepInput().withProcessName(SlackProcesses.CONNECT), connect);
         String url = connect.getValueString("authorizeUrl");
         String html = connect.getValueString(SlackProcesses.CONTINUE_STEP + ".html");
         assertThat(url).startsWith("https://slack.com/oauth/v2/authorize?").contains("&state=");
         assertThat(html).contains("<a href=\"" + url.replace("&", "&amp;") + "\"").contains(">Continue to Slack</a>");
         assertThat(html).doesNotContain("target=");
         assertThat(html).contains("approve connecting your Slack account");
         assertThat(SlackOAuthState.LIFETIME_SECONDS).isEqualTo(600);
         assertThat(html).contains("This link expires in 10 minutes.");
         assertThat(html.replaceAll("<[^>]*>", " ")).as("visible text").doesNotContain("https://", "slack.com", "state=");

         RunBackendStepOutput install = new RunBackendStepOutput();
         new SlackProcesses.ConnectStep().run(new RunBackendStepInput().withProcessName(SlackProcesses.INSTALL), install);
         assertThat(install.getValueString(SlackProcesses.CONTINUE_STEP + ".html"))
            .contains("installing this application for your organization", ">Continue to Slack</a>", "scope=chat");
      }
   }

   /*******************************************************************************
    ** Run as the UI runs it: the process stops on its one screen and the
    ** screen's HTML is among the values the UI API returns for it.
    *******************************************************************************/
   @Test
   void installRunStopsOnTheContinueScreenWithItsHtml() throws Exception
   {
      try(SlackTestEnv env = configured())
      {
         env.asOwner("alice").setPermissions(Set.of(SlackPermissions.CONNECT, SlackPermissions.INSTALL));
         RunProcessInput input = new RunProcessInput();
         input.setProcessName(SlackProcesses.INSTALL);
         input.setFrontendStepBehavior(RunProcessInput.FrontendStepBehavior.BREAK);
         RunProcessOutput output = new RunProcessAction().execute(input);
         assertThat(output.getException()).isEmpty();
         assertThat(output.getProcessState().getNextStepName()).hasValue(SlackProcesses.CONTINUE_STEP);
         assertThat(String.valueOf(output.getValues().get(SlackProcesses.CONTINUE_STEP + ".html")))
            .contains("<a href=\"https://slack.com/oauth/v2/authorize?", ">Continue to Slack</a>", "This link expires in 10 minutes.");
      }
   }

   /*******************************************************************************
    ** The Preferences action answers with the address and nothing else: the UI
    ** follows a message that is only an https address, and shows any other.
    *******************************************************************************/
   @Test
   void thePreferencesActionAnswersWithTheAddressAlone() throws Exception
   {
      try(SlackTestEnv env = configured())
      {
         env.asOwner("alice").setPermissions(Set.of(SlackPermissions.CONNECT, SlackPermissions.INSTALL));
         for(String name : List.of(SlackProcesses.CONNECT, SlackProcesses.INSTALL))
         {
            String message = new UserPreferencesAction().runAction("slack", name, Map.of()).getMessage();
            assertThat(message).as(name).startsWith("https://slack.com/oauth/v2/authorize?").doesNotContainAnyWhitespaces();
         }
      }
   }

   /*******************************************************************************
    ** After Slack, the browser lands on the Slack section of the host's
    ** Preferences page, which is under /app, with a fixed outcome code.
    *******************************************************************************/
   @Test
   void theCallbackReturnsToTheSlackPreferencesPage()
   {
      assertThat(SlackOAuthRouteProvider.RETURN_PATH).isEqualTo("/app/preferences?section=slack");
      assertThat(SlackOAuthRouteProvider.returnUrl("https://example.test/", null)).isEqualTo("https://example.test/app/preferences?section=slack&result=connected");
      assertThat(SlackOAuthRouteProvider.returnUrl("https://example.test", "authorization_denied"))
         .isEqualTo("https://example.test/app/preferences?section=slack&error=authorization_denied");
      assertThat(SlackOAuthRouteProvider.returnUrl(null, "connect_failed")).isEqualTo("/app/preferences?section=slack&error=connect_failed");
   }

   /*******************************************************************************
    ** An environment that lacks the public URL, the Slack app secrets or both
    ** says so, says which, and names the missing variables, never a value.
    *******************************************************************************/
   @Test
   void anEnvironmentWithoutSlackSaysWhatIsMissing() throws Exception
   {
      Function<String, String> noSecrets = name -> null;
      Function<String, String> onlyClientId = name -> "SLACK_CLIENT_ID".equals(name) ? CLIENT_ID_CANARY : null;
      Function<String, String> allSecrets = name -> "SLACK_TOKEN_KEY".equals(name) ? SlackTokenCipherTest.KEY_ONE : "fake-application-secret";

      assertThat(refusal(null, allSecrets)).isEqualTo("Slack is not set up in this environment: the public URL is not configured.");
      assertThat(refusal("https://example.test", noSecrets)).isEqualTo("Slack is not set up in this environment: "
         + "the Slack app secrets are not configured (missing SLACK_CLIENT_ID, SLACK_CLIENT_SECRET, SLACK_TOKEN_KEY).");
      assertThat(refusal(null, onlyClientId)).isEqualTo("Slack is not set up in this environment: "
         + "the public URL and the Slack app secrets are not configured (missing SLACK_CLIENT_SECRET, SLACK_TOKEN_KEY).")
         .doesNotContain(CLIENT_ID_CANARY);
   }

   /*******************************************************************************
    ** Start a connection every way a person can, in an environment built with
    ** the given public URL and secrets, and return the one refusal they all give.
    ** A user-facing exception is what the UI API shows as written.
    *******************************************************************************/
   private static String refusal(String publicBaseUrl, Function<String, String> secrets) throws Exception
   {
      try(SlackTestEnv env = SlackTestEnv.create(false, c -> c.withPublicBaseUrl(publicBaseUrl).withSecretResolver(secrets)))
      {
         env.asOwner("alice").setPermissions(Set.of(SlackPermissions.CONNECT));
         String expected = SlackConnect.notSetUp(env.config());
         assertThat(expected).isNotNull();
         assertThatThrownBy(() -> SlackConnect.startUrl("alice", "user")).isInstanceOf(QUserFacingException.class).hasMessage(expected);
         assertThatThrownBy(() -> new UserPreferencesAction().runAction("slack", SlackProcesses.CONNECT, Map.of()))
            .isInstanceOf(QUserFacingException.class).hasMessage(expected);
         assertThatThrownBy(() -> new SlackProcesses.ConnectStep().run(new RunBackendStepInput().withProcessName(SlackProcesses.CONNECT), new RunBackendStepOutput()))
            .isInstanceOf(QUserFacingException.class).hasMessage(expected);
         return (expected);
      }
   }

   /*******************************************************************************
    ** A configured environment has nothing to refuse.
    *******************************************************************************/
   @Test
   void aConfiguredEnvironmentIsNotRefused() throws Exception
   {
      try(SlackTestEnv env = configured())
      {
         assertThat(SlackConnect.notSetUp(env.config())).isNull();
      }
   }
}
