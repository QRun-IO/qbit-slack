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

package com.kingsrook.qbits.slack.processes;


import java.io.Serializable;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import com.kingsrook.qbits.slack.SlackQBitConfig;
import com.kingsrook.qbits.slack.delivery.SlackDispatcher;
import com.kingsrook.qbits.slack.metadata.SlackTables;
import com.kingsrook.qbits.slack.oauth.SlackConnect;
import com.kingsrook.qbits.slack.oauth.SlackOAuthState;
import com.kingsrook.qbits.slack.readiness.SlackReadiness;
import com.kingsrook.qbits.slack.template.SlackTemplates;
import com.kingsrook.qqq.backend.core.actions.processes.BackendStep;
import com.kingsrook.qqq.backend.core.exceptions.QException;
import com.kingsrook.qqq.backend.core.model.actions.processes.ProcessSummaryLine;
import com.kingsrook.qqq.backend.core.model.actions.processes.ProcessSummaryLineInterface;
import com.kingsrook.qqq.backend.core.model.actions.processes.RunBackendStepInput;
import com.kingsrook.qqq.backend.core.model.actions.processes.RunBackendStepOutput;
import com.kingsrook.qqq.backend.core.model.actions.processes.Status;
import com.kingsrook.qqq.backend.core.model.data.QRecord;
import com.kingsrook.qqq.backend.core.model.metadata.code.QCodeReference;
import com.kingsrook.qqq.backend.core.model.metadata.fields.QFieldMetaData;
import com.kingsrook.qqq.backend.core.model.metadata.fields.QFieldType;
import com.kingsrook.qqq.backend.core.model.metadata.processes.QBackendStepMetaData;
import com.kingsrook.qqq.backend.core.model.metadata.processes.QComponentType;
import com.kingsrook.qqq.backend.core.model.metadata.processes.QFrontendComponentMetaData;
import com.kingsrook.qqq.backend.core.model.metadata.processes.QFrontendStepMetaData;
import com.kingsrook.qqq.backend.core.model.metadata.processes.QProcessMetaData;
import com.kingsrook.qqq.backend.core.model.metadata.scheduleing.QScheduleMetaData;
import com.kingsrook.qqq.backend.core.processes.implementations.etl.streamedwithfrontend.AbstractLoadStep;
import com.kingsrook.qqq.backend.core.processes.implementations.etl.streamedwithfrontend.AbstractTransformStep;
import com.kingsrook.qqq.backend.core.processes.implementations.etl.streamedwithfrontend.ExtractViaQueryStep;
import com.kingsrook.qqq.backend.core.processes.implementations.etl.streamedwithfrontend.ProcessSummaryProviderInterface;
import com.kingsrook.qqq.backend.core.processes.implementations.etl.streamedwithfrontend.StreamedETLWithFrontendProcess;


/*******************************************************************************
 ** The qbit's scheduled processes. Hidden: they are never in navigation. The
 ** dispatch job runs on the config's scheduler every dispatchIntervalSeconds.
 *******************************************************************************/
public final class SlackProcesses
{
   public static final String CONNECT = "slack_connect";
   public static final String INSTALL = "slack_install";
   public static final String TEST_MESSAGE = "slack_test_message";
   public static final String DISCONNECT = "slack_disconnect";
   public static final String DISCONNECT_HERE = "slack_disconnect_here";
   public static final String FORGET = "slack_forget";
   public static final String UNINSTALL = "slack_uninstall";
   public static final String READINESS = "slack_check_readiness";
   public static final String CHECK_CHANNELS = "slack_check_channels";
   public static final String MAINTAIN = "slack_readiness";
   public static final String DISPATCH = "slack_dispatch";

   /** The one screen of Connect Slack and Install: its HTML is the process value "continue.html". */
   public static final String CONTINUE_STEP = "continue";

   /** The first screen of Uninstall: the typed workspace name that confirms it. */
   public static final String CONFIRM_STEP = "confirm";



   /*******************************************************************************
    ** Utility class.
    *******************************************************************************/
   private SlackProcesses()
   {
   }



   /*******************************************************************************
    ** The processes, for the producer.
    *******************************************************************************/
   public static List<QProcessMetaData> processes(SlackQBitConfig config)
   {
      QProcessMetaData dispatch = new QProcessMetaData().withName(DISPATCH).withLabel("Dispatch Slack Messages").withIsHidden(true)
         .withPermissionRules(SlackTables.permissionRules())
         .withStep(new QBackendStepMetaData().withName("run").withCode(new QCodeReference(ScheduledStep.class)));

      if(config.getSchedulerName() != null)
      {
         dispatch.withSchedule(new QScheduleMetaData().withSchedulerName(config.getSchedulerName())
            .withRepeatSeconds(config.getDispatchIntervalSeconds()).withInitialDelaySeconds(Math.min(config.getDispatchIntervalSeconds(), 30)));
      }
      QProcessMetaData readiness = new QProcessMetaData().withName(MAINTAIN).withLabel("Check Slack Readiness").withIsHidden(true)
         .withPermissionRules(SlackTables.permissionRules())
         .withStep(new QBackendStepMetaData().withName("run").withCode(new QCodeReference(ReadinessStep.class)));
      if(config.getSchedulerName() != null)
      {
         readiness.withSchedule(new QScheduleMetaData().withSchedulerName(config.getSchedulerName())
            .withRepeatSeconds(config.getReadinessIntervalMinutes() * 60).withInitialDelaySeconds(1));
      }
      return (List.of(dispatch, readiness, connectAction(CONNECT, "Connect Slack"), connectAction(INSTALL, "Install for my organization"),
         action(TEST_MESSAGE, "Send me a test message", SlackTables.CONNECTION).withMinInputRecords(1).withMaxInputRecords(1), action(DISCONNECT, "Disconnect and revoke at Slack", SlackTables.CONNECTION),
         action(DISCONNECT_HERE, "Disconnect here only", SlackTables.CONNECTION),
         action(FORGET, "Forget installation here", SlackTables.WORKSPACE), uninstallAction(),
         action(READINESS, "Check readiness", SlackTables.WORKSPACE),
         action(CHECK_CHANNELS, "Check channels", SlackTables.CHANNEL)));
   }



   /*******************************************************************************
    ** OAuth starts without requiring an existing connection or selected record.
    ** The one screen is an HTML component: a frontend step shows only the
    ** components it declares, so a view field alone renders an empty screen.
    *******************************************************************************/
   private static QProcessMetaData connectAction(String name, String label)
   {
      return (new QProcessMetaData().withName(name).withLabel(label).withTableName(SlackTables.CONNECTION)
         .withMinInputRecords(0).withPermissionRules(SlackTables.permissionRules())
         .withStep(new QBackendStepMetaData().withName("authorize").withCode(new QCodeReference(ConnectStep.class)))
         .withStep(new QFrontendStepMetaData().withName(CONTINUE_STEP).withLabel("Continue to Slack")
            .withComponent(new QFrontendComponentMetaData().withType(QComponentType.HTML))));
   }

   /*******************************************************************************
    ** Put the way to Slack on the process screen through the standard UI API.
    *******************************************************************************/
   public static class ConnectStep implements BackendStep
   {
      /*******************************************************************************
       ** No remote mutation happens until the user approves at Slack. The screen
       ** gets a link, not an address to copy; the address itself stays available
       ** to API clients in the authorizeUrl value.
       *******************************************************************************/
      @Override
      public void run(RunBackendStepInput input, RunBackendStepOutput output) throws QException
      {
         boolean install = INSTALL.equals(input.getProcessName());
         String url = com.kingsrook.qbits.slack.preferences.SlackPreferences.connect(install);
         output.addValue("authorizeUrl", url);
         output.addValue(CONTINUE_STEP + ".html", continueHtml(url, install));
      }
   }

   /*******************************************************************************
    ** What the screen says: one sentence about what happens next, the link to
    ** Slack's consent page (same tab, so Slack can return the browser here), and
    ** when the link stops working. The link carries its own style because a host
    ** UI may render links in process HTML like the text around them.
    *******************************************************************************/
   static String continueHtml(String authorizeUrl, boolean install)
   {
      String paragraph = "<p style=\"margin:0 0 12px\">";
      String what = install ? "Slack will ask you to approve installing this application for your organization and connecting your own Slack account."
         : "Slack will ask you to approve connecting your Slack account to this application.";
      return (paragraph + what + " Afterwards you return to your Slack preferences, which show the result.</p>"
         + paragraph + "<a href=\"" + escapeHtml(authorizeUrl) + "\" style=\"display:inline-block;padding:8px 16px;border-radius:6px;"
         + "background:#4A154B;color:#ffffff;font-weight:600;text-decoration:none\">Continue to Slack</a></p>"
         + "<p style=\"margin:0\">This link expires in " + SlackOAuthState.LIFETIME_SECONDS / 60 + " minutes. If it has expired, run this action again.</p>");
   }

   /*******************************************************************************
    ** Escape text for an HTML attribute or element.
    *******************************************************************************/
   private static String escapeHtml(String text)
   {
      return (text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;"));
   }

   /*******************************************************************************
    ** The scheduler's entry point.
    *******************************************************************************/
   public static class ScheduledStep implements BackendStep
   {
      /*******************************************************************************
       ** Dispatch the due messages.
       *******************************************************************************/
      @Override
      public void run(RunBackendStepInput input, RunBackendStepOutput output) throws QException
      {
         new SlackDispatcher().runOnce();
      }
   }

   /*******************************************************************************
    ** Standard streamed ETL Review and Result, never a navigation entry.
    *******************************************************************************/
   private static QProcessMetaData action(String name, String label, String table)
   {
      Map<String, Serializable> values = new HashMap<>();
      values.put(StreamedETLWithFrontendProcess.FIELD_SOURCE_TABLE, table);
      values.put(StreamedETLWithFrontendProcess.FIELD_DESTINATION_TABLE, table);
      values.put(StreamedETLWithFrontendProcess.FIELD_SUPPORTS_FULL_VALIDATION, true);
      values.put(StreamedETLWithFrontendProcess.FIELD_DO_FULL_VALIDATION, true);
      values.put(StreamedETLWithFrontendProcess.FIELD_PREVIEW_MESSAGE, label + " for selected records.");
      return (StreamedETLWithFrontendProcess.defineProcessMetaData(ExtractViaQueryStep.class, ActionTransform.class, ActionLoad.class, values)
         .withName(name).withLabel(label).withTableName(table).withPermissionRules(SlackTables.permissionRules()));
   }

   /*******************************************************************************
    ** Uninstall asks first for the workspace name, because it removes the Slack app
    ** from the Slack workspace for every environment that shares the app.
    *******************************************************************************/
   private static QProcessMetaData uninstallAction()
   {
      QProcessMetaData process = action(UNINSTALL, "Uninstall from Slack (all environments)", SlackTables.WORKSPACE);
      process.withStep(0, new QFrontendStepMetaData().withName(CONFIRM_STEP).withLabel("Confirm uninstall")
         .withComponent(new QFrontendComponentMetaData().withType(QComponentType.EDIT_FORM))
         .withFormField(new QFieldMetaData("confirmationText", QFieldType.STRING).withLabel("Type the workspace name to confirm. This removes the Slack app from the Slack workspace for every environment that uses it.")));
      return (process);
   }

   /*******************************************************************************
    ** Whether the session may run this action on this row.
    *******************************************************************************/
   private static boolean permitted(String process, QRecord row)
   {
      var session = com.kingsrook.qqq.backend.core.context.QContext.getQSession();
      boolean owner = session.hasPermission("slack.connect") && session.getUser().getIdReference().equals(row.getValueString("userId"));
      return (switch(process)
      {
         case TEST_MESSAGE -> session.hasPermission("slack.send") && session.getUser().getIdReference().equals(row.getValueString("userId"));
         case DISCONNECT, DISCONNECT_HERE -> session.hasPermission("slack.admin") || owner;
         case UNINSTALL -> session.hasPermission(com.kingsrook.qbits.slack.permissions.SlackPermissions.UNINSTALL)
            && Boolean.TRUE.equals(com.kingsrook.qbits.slack.support.SlackRuntime.config().getAllowWorkspaceUninstall());
         default -> session.hasPermission("slack.admin");
      });
   }

   /*******************************************************************************
    ** Readiness runs after storage startup; seeding preserves existing edits.
    *******************************************************************************/
   public static class ReadinessStep implements BackendStep
   {
      /*******************************************************************************
       ** Seed built-ins and refresh deployment and workspace snapshots.
       *******************************************************************************/
      @Override
      public void run(RunBackendStepInput input, RunBackendStepOutput output) throws QException
      {
         SlackTemplates.seed();
         SlackReadiness.run();
      }
   }

   /*******************************************************************************
    ** Review selected rows without remote calls or mutation.
    *******************************************************************************/
   public static class ActionTransform extends AbstractTransformStep implements ProcessSummaryProviderInterface
   {
      private final ArrayList<ProcessSummaryLineInterface> lines = new ArrayList<>();

      /*******************************************************************************
       ** Validate permissions before offering the action.
       *******************************************************************************/
      @Override
      public void runOnePage(RunBackendStepInput input, RunBackendStepOutput output) throws QException
      {
         var session = com.kingsrook.qqq.backend.core.context.QContext.getQSession();
         for(QRecord row : input.getRecords())
         {
            boolean permitted = permitted(input.getProcessName(), row);
            if(UNINSTALL.equals(input.getProcessName()))
            {
               reviewUninstall(input, row, permitted, output);
               continue;
            }
            lines.add(new ProcessSummaryLine(permitted ? Status.OK : Status.INFO, 1, permitted ? "Record will be processed" : "Record not permitted"));
            if(permitted)
            {
               output.getRecords().add(row);
            }
         }
      }

      /*******************************************************************************
       ** Uninstall says what it does before it runs, and goes ahead only for a workspace
       ** whose name was typed.
       *******************************************************************************/
      private void reviewUninstall(RunBackendStepInput input, QRecord row, boolean permitted, RunBackendStepOutput output)
      {
         String name = SlackConnect.expectedConfirmation(row);
         if(!permitted)
         {
            lines.add(new ProcessSummaryLine(Status.INFO, 1, "Uninstalling " + name + " is not available: it is turned off in this environment, or you do not hold the slack.workspace.uninstall permission. Use Forget installation here to remove Slack from this environment only."));
         }
         else if(!SlackConnect.confirms(row, input.getValueString("confirmationText")))
         {
            lines.add(new ProcessSummaryLine(Status.WARNING, 1, "Not uninstalled: type the workspace name exactly (" + name + ") to confirm. Uninstalling removes the Slack app from the Slack workspace for every environment and application that uses this Slack app. Use Forget installation here to remove Slack from this environment only."));
         }
         else
         {
            lines.add(new ProcessSummaryLine(Status.WARNING, 1, "Will remove the Slack app from the Slack workspace " + name + " for EVERY environment and application that uses this Slack app, not only this one."));
            output.getRecords().add(row);
         }
      }

      /*******************************************************************************
       ** Review summary.
       *******************************************************************************/
      @Override
      public ArrayList<ProcessSummaryLineInterface> getProcessSummary(RunBackendStepOutput output, boolean result)
      {
         return (lines);
      }
   }

   /*******************************************************************************
    ** Execute only after review, with fresh row authorization.
    *******************************************************************************/
   public static class ActionLoad extends AbstractLoadStep implements ProcessSummaryProviderInterface
   {
      private final ArrayList<ProcessSummaryLineInterface> lines = new ArrayList<>();

      /*******************************************************************************
       ** Service methods recheck current permissions and tenant visibility.
       *******************************************************************************/
      @Override
      public void runOnePage(RunBackendStepInput input, RunBackendStepOutput output) throws QException
      {
         for(QRecord row : input.getRecords())
         {
            if(CHECK_CHANNELS.equals(input.getProcessName()))
            {
               checkChannel(row, output);
               continue;
            }
            switch(input.getProcessName())
            {
               case TEST_MESSAGE ->
               {
                  var result = com.kingsrook.qbits.slack.preferences.SlackPreferences.testMessage(row.getValueInteger("id"));
                  if(result.status() != com.kingsrook.qbits.slack.outbox.SlackSendResult.Status.QUEUED)
                  {
                     throw (new QException("Slack test message could not be queued: " + String.join("; ", result.reasons())));
                  }
                  output.addValue("messageId", result.messageId());
               }
               case DISCONNECT -> SlackConnect.disconnect(row.getValueInteger("id"));
               case DISCONNECT_HERE -> SlackConnect.disconnectHere(row.getValueInteger("id"));
               case FORGET -> SlackConnect.forget(row.getValueInteger("id"));
               case UNINSTALL -> SlackConnect.uninstall(row.getValueInteger("id"), input.getValueString("confirmationText"));
               case READINESS ->
               {
                  if(!com.kingsrook.qqq.backend.core.context.QContext.getQSession().hasPermission("slack.admin"))
                  {
                     throw (new QException("Slack readiness action is not permitted"));
                  }
                  SlackReadiness.workspace(row.getValueInteger("id"));
               }
               default -> throw (new QException("Unknown Slack action"));
            }
            lines.add(new ProcessSummaryLine(Status.OK, 1, "Record processed"));
            output.getRecords().add(row);
         }
      }

      /*******************************************************************************
       ** Check one registered channel. A channel that needs attention is a
       ** warning, and a problem with one row (for example its workspace token)
       ** is an error for that row only, so it cannot stop the rest.
       *******************************************************************************/
      private void checkChannel(QRecord row, RunBackendStepOutput output) throws QException
      {
         if(!com.kingsrook.qqq.backend.core.context.QContext.getQSession().hasPermission("slack.admin"))
         {
            throw (new QException("Slack channel check is not permitted"));
         }
         String name = row.getValueString("name");
         try
         {
            switch(SlackReadiness.channel(row.getValueInteger("id")))
            {
               case USABLE -> lines.add(new ProcessSummaryLine(Status.OK, 1, "Channel " + name + " is ready"));
               case NEEDS_ATTENTION -> lines.add(new ProcessSummaryLine(Status.WARNING, 1, "Channel " + name + " needs attention: it is archived, not found, or the bot is not a member"));
               default -> lines.add(new ProcessSummaryLine(Status.WARNING, 1, "Slack could not confirm channel " + name + "; try again later"));
            }
         }
         catch(QException e)
         {
            lines.add(new ProcessSummaryLine(Status.ERROR, 1, "Channel " + name + " could not be checked: its workspace is unavailable"));
         }
         output.getRecords().add(row);
      }

      /*******************************************************************************
       ** Result summary.
       *******************************************************************************/
      @Override
      public ArrayList<ProcessSummaryLineInterface> getProcessSummary(RunBackendStepOutput output, boolean result)
      {
         return (lines);
      }
   }
}
