/*
 * Copyright (c) 2021-2026 Kingsrook, LLC
 * SPDX-License-Identifier: Apache-2.0
 */

/*
 * QQQ - Low-code Application Framework for Engineers.
 * Copyright (C) 2021-2026.  Kingsrook, LLC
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


import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import com.kingsrook.qbits.slack.metadata.SlackTables;
import com.kingsrook.qbits.slack.oauth.SlackConnect;
import com.kingsrook.qbits.slack.permissions.SlackPermissions;
import com.kingsrook.qbits.slack.processes.SlackProcesses;
import com.kingsrook.qbits.slack.support.SlackStore;
import com.kingsrook.qqq.backend.core.actions.preferences.UserPreferencesAction;
import com.kingsrook.qqq.backend.core.exceptions.QException;
import com.kingsrook.qqq.backend.core.model.actions.processes.ProcessSummaryLine;
import com.kingsrook.qqq.backend.core.model.actions.processes.RunBackendStepInput;
import com.kingsrook.qqq.backend.core.model.actions.processes.RunBackendStepOutput;
import com.kingsrook.qqq.backend.core.model.data.QRecord;
import com.kingsrook.qqq.backend.core.model.metadata.preferences.UserPreferenceActionMetaData;
import com.kingsrook.qqq.backend.core.model.metadata.processes.QFrontendStepMetaData;
import com.kingsrook.qqq.backend.core.model.metadata.processes.QProcessMetaData;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;


/*******************************************************************************
 ** Several environments share one Slack app (issue 36): removing Slack from one
 ** environment must not touch the others.  Forget and Disconnect here only never
 ** call Slack; the workspace-wide apps.uninstall is opt-in, has its own permission
 ** and asks for the workspace name.
 *******************************************************************************/
class SlackSharedAppTest
{
   /*******************************************************************************
    ** An environment with secrets, and the Slack app owned by it (opted in) or not.
    *******************************************************************************/
   private static SlackTestEnv environment() throws Exception
   {
      return (SlackTestEnv.create(false, c -> c.withSecretResolver(n -> "SLACK_TOKEN_KEY".equals(n) ? SlackTokenCipherTest.KEY_ONE : "test")));
   }



   /*******************************************************************************
    ** Forget installation here deletes this environment's tokens and calls nothing at
    ** Slack: no apps.uninstall, no auth.revoke.
    *******************************************************************************/
   @Test
   void forgetIsLocalOnly() throws Exception
   {
      try(SlackTestEnv env = environment())
      {
         int workspace = env.workspace("T1", null, "xoxb-test", "UBOT");
         int alice = env.connection("alice", workspace, "UA", "xoxp-alice");
         int bob = env.connection("bob", workspace, "UB", "xoxp-bob");
         int other = env.workspace("T2", null, "xoxb-other", "UBOT2");
         env.asOwner("admin").withPermissions(SlackPermissions.ADMIN);

         SlackConnect.forget(workspace);

         assertThat(env.slack().requests("apps.uninstall")).isEmpty();
         assertThat(env.slack().requests("auth.revoke")).isEmpty();
         assertThat(SlackStore.getWithToken(SlackTables.WORKSPACE, workspace).getValueString("botToken")).isNull();
         assertThat(SlackStore.get(SlackTables.WORKSPACE, workspace).getValueString("status")).isEqualTo("FORGOTTEN");
         assertThat(SlackStore.get(SlackTables.WORKSPACE, workspace).getValueString("botTokenFingerprint")).isNull();
         for(int connection : List.of(alice, bob))
         {
            assertThat(SlackStore.getWithToken(SlackTables.CONNECTION, connection).getValueString("userToken")).isNull();
            assertThat(SlackStore.get(SlackTables.CONNECTION, connection).getValueString("status")).isEqualTo("DISCONNECTED");
         }
         assertThat(SlackStore.getWithToken(SlackTables.WORKSPACE, other).getValueString("botToken")).as("another workspace is untouched").isNotNull();
         assertThat(SlackStore.get(SlackTables.WORKSPACE, other).getValueString("status")).isEqualTo("ACTIVE");
      }
   }



   /*******************************************************************************
    ** Forgetting needs the administration permission.
    *******************************************************************************/
   @Test
   void forgetNeedsAdmin() throws Exception
   {
      try(SlackTestEnv env = environment())
      {
         int workspace = env.workspace("T1", null, "xoxb-test", "UBOT");
         env.asOwner("alice").withPermissions(SlackPermissions.CONNECT);
         assertThatThrownBy(() -> SlackConnect.forget(workspace)).isInstanceOf(QException.class).hasMessageContaining("not permitted");
         assertThat(SlackStore.getWithToken(SlackTables.WORKSPACE, workspace).getValueString("botToken")).isNotNull();
      }
   }



   /*******************************************************************************
    ** Disconnect here only forgets the user's token locally; the revoking Disconnect
    ** still calls auth.revoke.
    *******************************************************************************/
   @Test
   void disconnectHereDoesNotRevoke() throws Exception
   {
      try(SlackTestEnv env = environment())
      {
         int workspace = env.workspace("T1", null, "xoxb-test", "UBOT");
         int alice = env.connection("alice", workspace, "UA", "xoxp-alice");
         int bob = env.connection("bob", workspace, "UB", "xoxp-bob");

         env.asOwner("alice").withPermissions(SlackPermissions.CONNECT);
         assertThatThrownBy(() -> SlackConnect.disconnectHere(bob)).isInstanceOf(QException.class);
         SlackConnect.disconnectHere(alice);
         assertThat(env.slack().requests("auth.revoke")).isEmpty();
         assertThat(SlackStore.getWithToken(SlackTables.CONNECTION, alice).getValueString("userToken")).isNull();
         assertThat(SlackStore.get(SlackTables.CONNECTION, alice).getValueString("status")).isEqualTo("DISCONNECTED");
         assertThat(SlackStore.getWithToken(SlackTables.CONNECTION, bob).getValueString("userToken")).as("another user is untouched").isNotNull();
         assertThat(SlackStore.getWithToken(SlackTables.WORKSPACE, workspace).getValueString("botToken")).isNotNull();

         env.asOwner("bob").withPermissions(SlackPermissions.CONNECT);
         SlackConnect.disconnect(bob);
         assertThat(env.slack().requests("auth.revoke")).as("the revoking disconnect still tells Slack").hasSize(1);
         assertThat(SlackStore.get(SlackTables.CONNECTION, bob).getValueString("status")).isEqualTo("REVOKED");
      }
   }



   /*******************************************************************************
    ** The workspace-wide uninstall is refused unless the host opted in, the session holds
    ** its own permission (administration alone is not enough) and the workspace name was
    ** typed; refusals never reach Slack.
    *******************************************************************************/
   @Test
   void uninstallIsGated() throws Exception
   {
      try(SlackTestEnv env = environment())
      {
         assertThat(env.config().getAllowWorkspaceUninstall()).as("opt-in").isFalse();
         int workspace = env.workspace("T1", null, "xoxb-test", "UBOT");
         int alice = env.connection("alice", workspace, "UA", "xoxp-alice");
         env.asOwner("admin").withPermissions(SlackPermissions.ADMIN, SlackPermissions.UNINSTALL);

         assertThatThrownBy(() -> SlackConnect.uninstall(workspace, "Team T1")).hasMessageContaining("turned off").hasMessageContaining("Forget installation here");

         env.config().withAllowWorkspaceUninstall(true);
         env.asOwner("admin").withPermissions(SlackPermissions.ADMIN);
         assertThatThrownBy(() -> SlackConnect.uninstall(workspace, "Team T1")).hasMessageContaining("not permitted");

         env.asOwner("admin").withPermissions(SlackPermissions.ADMIN, SlackPermissions.UNINSTALL);
         for(String typed : new String[] { null, "", "  ", "team t1", "Team", "Team T1 and more" })
         {
            assertThatThrownBy(() -> SlackConnect.uninstall(workspace, typed)).hasMessageContaining("type the workspace name exactly: Team T1");
         }
         assertThat(env.slack().requests("apps.uninstall")).isEmpty();
         assertThat(SlackStore.getWithToken(SlackTables.WORKSPACE, workspace).getValueString("botToken")).isNotNull();

         SlackConnect.uninstall(workspace, " Team T1 ");
         assertThat(env.slack().requests("apps.uninstall")).hasSize(1);
         assertThat(SlackStore.get(SlackTables.WORKSPACE, workspace).getValueString("status")).isEqualTo("UNINSTALLED");
         assertThat(SlackStore.getWithToken(SlackTables.WORKSPACE, workspace).getValueString("botToken")).isNull();
         assertThat(SlackStore.getWithToken(SlackTables.CONNECTION, alice).getValueString("userToken")).as("the connections of an uninstalled workspace are gone too").isNull();
      }
   }



   /*******************************************************************************
    ** The Slack team id is accepted as the typed confirmation.
    *******************************************************************************/
   @Test
   void uninstallAcceptsTheTeamId() throws Exception
   {
      try(SlackTestEnv env = environment())
      {
         env.config().withAllowWorkspaceUninstall(true);
         int workspace = env.workspace("T1", null, "xoxb-test", "UBOT");
         env.asOwner("admin").withPermissions(SlackPermissions.ADMIN, SlackPermissions.UNINSTALL);
         SlackConnect.uninstall(workspace, "T1");
         assertThat(env.slack().requests("apps.uninstall")).hasSize(1);
      }
   }



   /*******************************************************************************
    ** The Review screen of Uninstall says what it does, and lets the record through only
    ** with the typed name; when it is not available it points to Forget.
    *******************************************************************************/
   @Test
   void uninstallReviewSaysWhatItDoes() throws Exception
   {
      try(SlackTestEnv env = environment())
      {
         int workspace = env.workspace("T1", null, "xoxb-test", "UBOT");
         env.asOwner("admin").withPermissions(SlackPermissions.ADMIN, SlackPermissions.UNINSTALL);

         assertThat(review(workspace, "Team T1").lines).singleElement().satisfies(line ->
         {
            assertThat(line.getMessage()).contains("not available", "turned off", "Forget installation here");
         });

         env.config().withAllowWorkspaceUninstall(true);
         Review notTyped = review(workspace, null);
         assertThat(notTyped.passed).isEmpty();
         assertThat(notTyped.lines).singleElement().satisfies(line ->
         {
            assertThat(line.getMessage()).contains("Not uninstalled", "type the workspace name exactly (Team T1)", "every environment", "Forget installation here");
         });

         Review typed = review(workspace, "Team T1");
         assertThat(typed.passed).hasSize(1);
         assertThat(typed.lines).singleElement().satisfies(line ->
         {
            assertThat(line.getMessage()).contains("EVERY environment", "Team T1");
         });
      }
   }



   /*******************************************************************************
    ** The process definitions: a local-only action for each, and an Uninstall that asks
    ** for the workspace name first, under its own permission.
    *******************************************************************************/
   @Test
   void processDefinitions() throws Exception
   {
      try(SlackTestEnv env = environment())
      {
         List<QProcessMetaData> processes = SlackProcesses.processes(env.config());
         QProcessMetaData forget = named(processes, SlackProcesses.FORGET);
         QProcessMetaData here = named(processes, SlackProcesses.DISCONNECT_HERE);
         QProcessMetaData revoke = named(processes, SlackProcesses.DISCONNECT);
         QProcessMetaData uninstall = named(processes, SlackProcesses.UNINSTALL);
         assertThat(forget.getTableName()).isEqualTo(SlackTables.WORKSPACE);
         assertThat(here.getTableName()).isEqualTo(SlackTables.CONNECTION);
         assertThat(revoke.getLabel()).contains("revoke at Slack");
         assertThat(uninstall.getLabel()).contains("all environments");
         QFrontendStepMetaData first = (QFrontendStepMetaData) uninstall.getStepList().getFirst();
         assertThat(first.getName()).isEqualTo(SlackProcesses.CONFIRM_STEP);
         assertThat(first.getFormFields().stream().map(f -> f.getName())).containsExactly("confirmationText");
         assertThat(SlackPermissions.ALL).contains(SlackPermissions.UNINSTALL);
         assertThat(SlackPermissions.UNINSTALL).isEqualTo("slack.workspace.uninstall");
      }
   }


   /*******************************************************************************
    ** In the user preferences, Disconnect here only forgets the connection without telling
    ** Slack, and no action is left on the row.
    *******************************************************************************/
   @Test
   void preferencesOfferDisconnectHere() throws Exception
   {
      try(SlackTestEnv env = environment())
      {
         int workspace = env.workspace("T1", null, "xoxb-test", "UBOT");
         int own = env.connection("alice", workspace, "UA", "xoxp-alice");
         env.asOwner("alice").withPermissions(SlackPermissions.CONNECT);
         var action = new UserPreferencesAction();
         assertThat(action.getSection("slack").getSection().getActions()).extracting(UserPreferenceActionMetaData::getName)
            .contains(SlackProcesses.DISCONNECT_HERE, SlackProcesses.DISCONNECT);

         var result = action.runAction("slack", SlackProcesses.DISCONNECT_HERE, Map.of("rowKey", String.valueOf(own)));
         assertThat(result.getMessage()).contains("disconnected here");
         assertThat(env.slack().requests("auth.revoke")).isEmpty();
         assertThat(result.getSection().getValues().getLists().get("connections").get(0).getValues()).containsEntry("status", "DISCONNECTED");
         assertThat(result.getSection().getValues().getLists().get("connections").get(0).getActionNames()).isEmpty();
      }
   }



   /*******************************************************************************
    ** The named process.
    *******************************************************************************/
   private static QProcessMetaData named(List<QProcessMetaData> processes, String name)
   {
      return (processes.stream().filter(p -> name.equals(p.getName())).findFirst().orElseThrow());
   }



   /*******************************************************************************
    ** What the review of Uninstall said and which records it let through.
    *******************************************************************************/
   private record Review(List<ProcessSummaryLine> lines, List<QRecord> passed)
   {
   }



   /*******************************************************************************
    ** Run the review (transform) step of Uninstall on a workspace.
    *******************************************************************************/
   private Review review(int workspace, String confirmationText) throws Exception
   {
      RunBackendStepInput input = new RunBackendStepInput().withProcessName(SlackProcesses.UNINSTALL);
      input.addValue("confirmationText", confirmationText);
      input.setRecords(List.of(SlackStore.get(SlackTables.WORKSPACE, workspace)));
      RunBackendStepOutput output = new RunBackendStepOutput().withRecords(new ArrayList<>());
      SlackProcesses.ActionTransform transform = new SlackProcesses.ActionTransform();
      transform.runOnePage(input, output);
      List<ProcessSummaryLine> lines = new ArrayList<>();
      transform.getProcessSummary(output, false).forEach(line ->
      {
         ProcessSummaryLine candidate = (ProcessSummaryLine) line;
         candidate.pickMessage(false);
         lines.add(candidate);
      });
      return (new Review(lines, output.getRecords()));
   }
}
