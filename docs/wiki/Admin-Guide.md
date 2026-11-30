# Administration and setup

**Requires: Admin.** Open **Admin**. The Administration toolbar lets you switch between Overview, Users, Service tokens, Website, Legal pages and Access. Use the settings search to jump directly to a control. When a form has unsaved edits, links to another admin section open in a new tab so you can return to the draft.

| I need to… | Open | Finish by… |
| --- | --- | --- |
| Invite someone or change roles | **Users** | Save the roles so the user can sign in again. |
| Manage automation credentials | **Service tokens** | Create, rotate or revoke a token. |
| Configure email and registration | **Site settings** | Send a test email before enabling registration. |
| Choose website languages | **Site settings** | Save available languages and the default. |
| Change visitor access | **Anonymous browsing** | Save the policy and limits with fresh MFA. |
| Create a constitution or manage its structure | **Constitutions** | Inspect the structure preview before text entry. |
| Import content | **Import** | Upload a prepared constitution file, review the content, then publish it in a separate step. |
| Publish operator or privacy details | **Legal pages** | Save, inspect the saved preview, then publish. |

![Administration overview grouped by task](https://raw.githubusercontent.com/wiki/julianhoelz94/Verfassung/media/admin-overview-en.png)
*Choose the task group before opening a workspace.*

![Import page with structure selection before file upload](https://raw.githubusercontent.com/wiki/julianhoelz94/Verfassung/media/admin-import-en.png)
*Choose where the content belongs before uploading. “Paste JSON instead” opens advanced input.*

The account menu groups Browse, Editorial and Admin destinations. Open a group to see its links; the current workspace group starts expanded. Account and sign-out remain directly accessible.

Under **Users**, find the account by email and open it to manage its roles or access. Invitations and **Edit roles** offer labeled role checkboxes with short explanations. New invitations select **Reader** by default; choose the roles the person needs. Use **Update roles** to save an existing account's roles or **Cancel** to discard the selection. Open **Service tokens** to manage credentials for automation.

## Constitution structure preview

Creation, existing constitution settings and import setup review use the same **Details / Structure / Documents / Review / History** tabs. **Overview** toggles the left hierarchy pane using the reader’s toolbar control. The selected level and live reading preview sit beside each other on wide screens and stack on smaller screens. Review retains each workflow’s existing save/confirmation gates. Switching tabs or hiding the overview keeps entered fields and unfinished document uploads available. Existing constitutions are listed under Details on the creation page.

In **Constitutions**, create a constitution through **Details → Structure → Review & create**. The **Reader preview** shows how the configured units appear to readers. Hover over a unit, focus it with the keyboard, or tap it to inspect its structure, display settings, and editing permissions; press Escape or tap outside to dismiss the annotation.

Choose one of five starting templates inspired by Germany, France, India, South Africa or Spain, then adjust it. In **Structure**, choose a level in **Levels** and use **Display / Structure / Editing** to configure it. Right-click a level, use its **⋯** button or press Shift+F10 to add a child, insert a level between the named parent and child, connect an existing level or add a top-level kind. Indentation follows the allowed connections, including multiple paths. Orange levels have no path from a top-level kind: connect them, allow them at the top level or remove them before saving.

**Numbers / identifiers** are literal values such as `46a` or `(2a)`, with no automatic numbering. **Unit headings** are individual titles, separate from the kind name and wording. Information buttons explain these choices; preview metadata has hover, keyboard and touch explanations. **Preview** offers illustrative text covering all configured kinds; import review also retains the actual source sample.

Existing settings use **Review impact** before saving. A previous revision in **History** can be restored as an unsaved draft and checked again. **Documents** uses the shared upload/library controls. A new constitution must be created before attaching its documents. In import setup, structural and editing permissions remain read-only: request changes from the importer. Display adjustments, source/identity, changes and final confirmation retain separate tasks. Confirmation creates the constitution settings without importing or publishing the full text.

Consecutive sentence units configured as running text flow together. Unnumbered parent text between units starts a separate paragraph. Supplied source samples retain their original order.

If confirmation of an import structure is interrupted, use **Resume confirmation** on the same proposal. Its reviewed revision stays fixed while confirmation runs; display settings and change requests remain unavailable. If another attempt is active, reload or retry after two minutes. Recovery reuses the original constitution creation and reviewed outline; it does not confirm a newer client revision or publish imported text.

## First installation

Changing roles or disabling an account revokes its sessions, pending enrollment challenges and personal MCP/OAuth credentials. Disabling an invited account also invalidates the invitation. Re-enabling does not restore revoked credentials. Automation service tokens retain separate rotation/revocation controls.


A new installation opens only the setup login until the designated deployment administrator finishes configuration. Production prepares HTTPS before showing the password form. Sign in using the administrator credentials supplied in the deployment environment, complete authenticator setup when requested, and follow the grouped setup page.

Review the available website languages (all supported languages are selected initially), visitor access and registration policy. The visitor-access page offers **Back to setup**, including after saving its policy. Supply and explicitly publish the real shared operator contact details and the required German/English legal texts. Under **Email and self-registration**, **Configure email later** disables SMTP editing, test mail, and self-registration. Save this choice in the same form; existing SMTP details are kept. To offer self-registration later, clear that choice, configure and enable outgoing mail, save valid SMTP settings, and send a test email before enabling registration. New users must confirm their email address. The final review lists remaining required work and opens access only when server validation succeeds.

Setup progress and completion are stored in Identity Postgres. Ordinary container replacement and application upgrades do not restart the wizard. Keep the same databases and encryption key. After completion, settings remain available under **Admin → Site settings**, including languages, access, email, legal information, and connection status. Values supplied through the deployment environment are identified as managed there; secret values are never displayed.

The wizard does not replace verification of actual production operator/hosting information tracked by VER-269.


## Settings and publication details

<details>
<summary>Email, legal pages, translation providers and visitor limits</summary>



Open **Admin** for **Users**, **Site settings**, **Constitutions**, and **Import**. Search Users to find accounts, invite people, assign roles, and revoke sessions. In Site settings, configure outgoing mail, send a test email to a specified recipient, and enable or disable self-registration. New installations start with mail and self-registration disabled; configure and test mail before enabling registration. In Constitutions, create a constitution or manage its structure and inspect its preview before authors enter text. In Import, choose an existing constitution or a new structure proposal, then select the JSON file. **Paste JSON instead** opens the advanced text input. Inspect the structure preview and imported content; the content becomes public only after review and a separate publication step.

Admin also contains **Legal pages**. Save a private draft of the Impressum or Datenschutzerklärung, review its content and then publish it as a separate action. Confirm real operator details before public launch. Changes to legal pages do not publish constitutional text.

The German and English legal texts have separate drafts and publication steps. Edit the imprint text and its shared name, address and email in one form. Choose **Save draft** once, review the **Saved draft preview**, then choose **Publish reviewed imprint**. Each action updates the selected language's text and the shared contact details together. The other language's text remains unchanged; the published contact record is shared by both languages. Keep contact details out of the prose and replace the sample text before publication. A missing English publication falls back to the German original with a notice.

Validation failures publish neither the text nor contact changes. Errors identify example content, duplicated contact details, or a stale draft that needs reloading. Unsaved edits are not included in publication; review the saved preview before publishing.

An imprint published before this feature may still contain its address in the body. Its public display keeps that legacy body without appending the new shared contact record. Remove the embedded address, save a new draft, and publish it to switch to the shared record.

Under **Admin → Site settings → Content translation**, choose Disabled, Google Translate or DeepL and configure the matching shared API key. Provider changes require a key for the new provider. The shared Google path reserves characters before each provider call and stops at 500,000 characters per UTC month or any rolling 31-day period. Cached results do not consume another reservation. A user's personal Google key bypasses the shared quota. Review provider data handling before enabling translation; source content is sent only after a signed-in user opts in or enables the account-wide automatic setting.

In **Anonymous browsing**, an administrator can allow or block browsing without a signed-in account. Set positive API request limits separately for each IP address and for all anonymous visitors together, using a window in minutes, hours, or days. Saving this setting requires a fresh MFA step-up. Clearing **Allow anonymous browsing** sets the effective allowance to zero. Your configured limits stay visible. Select the checkbox again to continue editing them. Sign-in and account creation remain available to visitors when browsing is blocked.


</details>

[[Account guide|Account-Guide]] · [[Editorial guide|Editorial-Guide]] · [[Deutsch|Admin-Guide-de]]
