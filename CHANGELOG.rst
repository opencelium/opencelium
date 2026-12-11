*********
Changelog
*********

5.3.1
========

:Date: December 10, 2026

Features
--------
* Paths into Global Variables — read a single field of a global variable, e.g. {{global.devices.new_devices[i].hostname}}, in conditions, loops, request bodies, headers and URLs
* Edit API Definitions as XML — open an invoker's stored XML file from the API definition list, edit it and save it after a check
* Master Password for Editing API Definitions — the edit wizard and Edit as XML ask for the master password first, when one is configured

Fixes
--------

* Fix paged operations sending only the first request in workflows that use the default connector (OC-1703)
* Keep paged operations, pagination, icon and category tags when an invoker is saved in the edit wizard (OC-1703)
* Keep private and protected required data when an invoker is saved in the edit wizard, and show their real visibility (OC-1703)
* Mark a global path that uses an iterator no surrounding loop has and block saving it (OC-1702, OC-1711)
* Follow quoted keys and leave loop iterator references empty in the script playground (OC-1711)
* Fix invoker XML from the edit wizard and download so saving an invoker no longer fails with 500 (OC-1713)
* Allow saving invokers whose response is a list again, e.g. Zammad's UserList (OC-1702)
* Allow sending a request without a body and show "No body" instead of {} in execution logs (OC-1705)
* Keep the onboarding checklist from covering fullscreen dialogs (OC-1702)
* Remove antd deprecation warnings logged by every input field (OC-1702)
* Show the frontend version on the login page instead of a fixed 5.3 (OC-1502)
* Show an XML tag icon for Edit as XML and a braces icon for Edit as JSON (OC-1715)
* Upgrade i18next to 26.7.2 for security advisory GHSA-6jcc-5g8w-32mx (OC-1712)


5.3
========
 
:Date: November 25, 2026

Features
--------
* Global Variables — keep values such as URLs, IDs or counters in one place and use them in every workflow: fixed constants, values that runs can update, and script variables that calculate their value when asked
* Request Playground for Single Methods — try one request on its own with your own test values and see the real response, without running the whole workflow
* Open Requests in Playground from Execution Logs — take a request from a finished run into the playground, change it and send it again to find out why it failed
* cURL Export for Single Methods — copy a method's request as a ready-to-run cURL command for a terminal, a colleague or a support ticket
* Schedule Calendar with Day, Week, Month and Agenda Views — see when your workflows are due to run on a calendar instead of reading cron expressions
* Workflow Check with Problems Panel — the editor checks the workflow while you build it and collects every error and warning in one panel, each a click away from the step it belongs to
* Edit Workflows as JSON — open a workflow as JSON to read, copy or change it directly
* Copy and Paste Nodes Between Workflows — build a part once and paste it into another workflow, together with the references between the copied steps
* Reference Remapping Before Deleting a Step — when a step is deleted, choose which step its fields should read from instead of losing their references
* Field Binding Lens — see on the canvas which field is filled from which method, and open the one you click for editing
* Workflow Minimap — keep the overview in a large workflow, move the view and jump to the steps that have problems
* Method Jumps to Other Workflow Elements — let a method continue at another step instead of the next one, skipping everything in between
* JsonPath Operations and Reference Validation — pick fields more precisely (every entry, the last entry, the number of entries, all key names) and get told right away when a path is invalid or missing from the response
* Script Playground for Transformations — write a transformation script, run it against test values and see the result immediately, without starting the workflow
* Reworked Notification Node — set up notifications step by step, with the same field picker as everywhere else and the step's own name in the execution log
* Guided Tours and Interactive Workflow Tutorial — tours through the interface and a hands-on tutorial that builds a first workflow with you
* Help Menu and Changelog Page — help, tours, the Service Portal and what each release brought, all reachable from the top bar
* Duplicate Connector — copy an existing connector instead of setting the same one up again
* API Definition Sync with the Service Portal — fetch and update API definitions directly from the OpenCelium Service Portal
* Login with Username for Users without an Email — accounts without an email address can sign in with their username

Fixes
--------

* Fix SSL setting being inverted on /connection/remoteapi (OC-1692)
* Fix repeated rows for duplicate keys in the system configuration (OC-1685, OC-1690)
* Resolve the application.yml location from OPENCELIUM_CONFIG_FILEPATH (OC-1689)
* Run template and connection upgraders again on update to 5.3 (OC-1679)
* Keep request URLs as written and encode reference values and square brackets on the backend (OC-1651, OC-1677)
* Return a non-JSON success response as text with its real status (OC-1598)
* Escape JSON and XML request bodies and send text bodies as UTF-8 (OC-1598)
* Answer 409 when a workflow or category title is already in use (OC-1598)
* Set hasLog once the execution log is stored (OC-1691)
* Keep list search, filters, sort and page when navigating back (OC-1686)
* Show only the Sent/Received and Headers tabs in execution log details (OC-1675)
* Clear the master password when the session ends (OC-1672)
* Fix the cron picker rewriting expressions and shifting weekdays (OC-1666)
* Fix typing in the cron field and show one clear error for an invalid cron expression (OC-1580)
* Show schedule run times in the server time zone (OC-1670)
* Keep the workflow editor visible while connectors are reloaded (OC-1656)
* Fix loading workflows with deleted connectors (OC-1646)
* Fix PKIX errors for trust-any-certificate connectors in the GraphQL body editor (OC-1581)
* Fix a connector's health status being treated as an API error (OC-1581)
* Show enhancement values only while debugging a test run (OC-1580)
* Check file type and size on uploads and allow templates and API definitions up to 1 GB (OC-1580, OC-1634)
* Allow users without an email address; email or username is required (OC-1575, OC-1660)
* Explain that accounts without an email address cannot reset their password (OC-1660)
* Fix user group updates using the wrong endpoints (OC-1568)
* Show the correct error for a wrong master password instead of "Unknown error" (OC-1517)


5.2
========
 
:Date: October 7, 2026

Features
--------
* Field Reference Overview
* Automatic Field Reference Remapping
* UI Onboarding Tour
* Gravatar Support
* Easy Connector Replacement
* Multi-Node Selection via Mouse Drag

Fixes
--------

* Fix buffered log blocks being stored for failed executions (OC-1539)
* Fix incorrect execution percentage displayed in the scheduler list (OC-1535)
* Fix connector and invoker icons not being readable with different themes (OC-1544)
* Allow username to be used as login ID when creating users (OC-1545)
* Fix invoker dialog scrolling completely instead of only scrolling the content area (OC-1546)
* Fix console error when opening step 2 (Authentication) of the Invoker details (OC-1547)
* Fix fields appearing editable in the Invoker details view (OC-1549)
* Update backup link in the update wizard (OC-1553)
* Prevent storing decrypted connector credentials (OC-1570)
* Prevent double encryption of credentials in the findById decrypt fallback (OC-1571)
* Fix incorrect "Status" selection in the operator condition dialog for body fields containing .status (OC-1573)
* Fix error when loading the i-doit-OTRS template (OC-1643)
* Fix error when filtering and selecting fields in references (OC-1582)
* Fix issues with double quotes in request URLs (OC-1597)
* Prevent duplicate requests when saving the workflow name (OC-1609)
* Prevent access to usage and execution statistics without a valid subscription (OC-1610)
* Fix empty IF operator conditions after upgrading from 4.8 to 5.1 (OC-1618)
* Fix issues identified during internal testing (OC-1631)
* Fix template condition validation (OC-1632)
* Enable multi-node selection and moving nodes together using commands (OC-1633)


5.1
========
 
:Date: August 28, 2026

Features
--------
* OpenID Connect (SSO) authentication as an additional login method
* Joint Element for connecting workflow paths
* Debugger mode for Test Run
* Undo/Redo in the Workflow Editor
* Change History in the Workflow Editor
* Comment Boxes in the Workflow Editor

Fixes
--------
 
* Fix NullPointerException in ExecutionAspect.fillDefaultRecipients on scheduled runs (OC-1560)
* Author test templates for workflow integration cases (OC-1475)
* Investigate missing initial snapshot for /scheduler/running/all WebSocket topic (OC-1527)
* Implement Secure Change Password API Endpoint (OC-1334)
* Implement Forgot Password functionality in the backend (OC-1328)
* Enhance webhook variables (OC-411)
* Add customizable data masking in logs (OC-950)
* Add Undo functionality for partial update/save operations (OC-774)
* Replace templates during import (OC-694)
* Support multiple fail and success responses (OC-893)
* Persist connection editor settings in the database (OC-905)
* Fix LDAP first-login failure for users without an email address (OC-1541)
* Add validation to ensure methods contain a connector (OC-1503)
* Rename audit columns to *_at and expose list-view fields for Connector and Connection (OC-1512)
* Refactor getAllRunningJobs to return every concurrent execution with startTime (OC-1409)
* Refactor log-files endpoint (OC-1222)
* Refactor WebSocket handling (OC-1067)
* Support header, status and body in direct references (OC-909)
* Support new array structures from jsonPath (OC-912)
* Fix category filter when using the paginator (OC-916)
* Remove obsolete ZIP and JAR files (OC-871)
* Support new and old structures in Operators (OC-1030)
* Add UI object to Connection (OC-1029)
* Support enabling/disabling debug mode and improve UI feedback for missing logs (OC-1135)
* Enhance support file handling and WebSocket notifications (OC-1039)
* Validate YAML changelog (OC-1061)
* Improve template migration (OC-1066)
* Add master password support for connectors (OC-1108)
* Add partial update support for connectors (OC-1109)
* Create endpoint for retrieving logs (OC-1116)
* Update log structure (OC-1117)
* Add sorting to Connections and Schedules (OC-1216)
* Move Polyglot to an external service JAR (OC-1223)
* Delete obsolete log_data documents when log files or connections are removed (OC-1536)
* Improve Connection Editor (OC-1260)
* Improve the Overview panel in the Dashboard (OC-1329)
* Improve Login Page (OC-1273)
* Implement general UI and usability improvements (OC-1282)
* Remove obsolete JAR files manually (OC-1287)
* Show the correct error during Invoker synchronization (OC-1301)
* Fix Webhook support in SplitString (OC-1305)
* Fix LIKE operator behavior (OC-1307)
* Implement Connection Versioning (OC-1317)
* Implement Connection Versioning in the backend (OC-1322)
* Add timeline for Connection Versioning (OC-1326)
* Integrate log downloads into LogsView (OC-1327)
* Add Overview data to the backend (OC-1331)
* Integrate Forgot Password functionality (OC-1333)
* Allow users to set their password in the profile (OC-1336)
* Integrate the Create Connection dialog (OC-1338)
* Integrate header and status information (OC-1340)
* Add inline editing for connection titles (OC-1341)
* Save widget settings when adding a user (OC-1342)
* Integrate Connection Versioning into the UI (OC-1361)
* Integrate Logs into the UI (OC-1362)
* Implement Start Node for workflows (OC-1363)
* Implement Connector Method Node for workflows (OC-1364)
* Implement Operator Nodes for IF and Loop operations (OC-1365)
* Implement HTTP Request Node (OC-1366)
* Implement workflow edges (OC-1367)
* Support multiple API methods in a Connection (OC-1406)
* Add endpoints to view and update application.yml properties (OC-1419)
* Clean up orphaned test connections (OC-1436)
* Improve workflow saving (OC-1437)
* Integrate query parameter table for endpoints (OC-1445)
* Add drag-and-drop support for workflow nodes (OC-1459)
* Integrate scheduling into workflows (OC-1462)
* Add keyboard shortcuts (OC-1469)
* Add HTTP Method configuration to HTTP Request Node (OC-1472)
* Improve delete functionality (OC-1508)
* Improve confirmation text when removing entities (OC-1521)
* Highlight execution log entries containing errors (OC-1529)
* Add modifiedAt and modifiedBy fields to the connector list (OC-1530)
* Make delete icons consistent across the UI (OC-1525)
* Optimize the workflow before saving (OC-1531)
* Update LDAP form headers (OC-1533)
* Redirect to the home page after login if the redirect URL does not exist (OC-1534)
* Refactor and optimize code (OC-1520)
* Add animation for Test Run execution (OC-1532)
* Add Debugger to the workflow editor (OC-1542)
* Improve user update functionality without requiring password fields (OC-1522)
* Add validation for Invoker names (OC-1550)
* Add footer to the application (OC-1551)
* Add documentation navigation icon to the top bar (OC-1552)
* Add resizable columns to tables (OC-1559)
* Save theme settings and logo on the server (OC-1555)
* Add Invoker functionality (OC-1554)
* Save language preferences in user settings (OC-1564)
* Add close icon to error messages (OC-1565)
* Make connector and invoker images consistent (OC-1566)
* Add Undo/Redo functionality to the workflow editor (OC-1562)
* Add Note element to the workflow editor (OC-1563)
* Add image cropping when uploading connector icons (OC-1567)
* Add UserGroup update functionality (OC-1568)
* Report the connector and field associated with an undecryptable credential (OC-1572)
* Improve the Test Run alert message (OC-1574)
* Separate email and username into distinct user fields in forms, lists and profiles (OC-1575)


Major Relase :loudspeaker:
========

5.0
========
 
:Date: July 30, 2026

Features
--------
* New Workflow Editor
* Unlimited API Requests within a Workflow
* Support for complex and bidirectional integrations
* Blank HTTP Request
* Trigger Workflow
* Live Connector Availability Monitoring
* Completely redesigned UI based on Ant Design
* Global Command Interface (CLI)
* Edit application.yml directly from the UI
* New Dashboard with Graphs
* New Service Portal


Fixes
--------
* Log offset not persisted to DB during buffered writes for long-running executions (OC-1404)
* Preserve original connection error cause in ReferenceExtractor instead of overriding it (OC-1430)
* Fix array emptiness check for ConfigItem in OC 4.6.1 (type mismatch error) (OC-1395)
* Error during migration from 4.4 --> 4.5.1 (OC-1408)
* Add support for direct references in URLs (OC-1415)
* Test connection cleanup fails (OC-1418)
* Loop ref is null in connection (OC-1420)
* Connection Gone After removing Invoker (OC-1426)
* Return a clear error message when field types do not match (OC-1427)
* Fix missing invoker method in connector method list during connection building (OC-1428)
* Fix incorrect array index format in fieldBinding when binding first units[] element (OC-1429)
* Fix IF object expression missing {% %} wrapper when created from UI (OC-1431)
* Error when using dir ref in URL (OC-1435)
* Fix delete group in If Operator (OC-1438)
* Fix delete conjunction in If Operator (OC-1439)
* Fix root object reference (OC-1443)
* Migration strategy from old to 5.0 version (OC-1461)
* Application craches during D&D (OC-1463)
* D&D edge zone does not work if it is long (OC-1464)
* After uploading old template the workflow elements position is on each other (OC-1466)
* Fix duplicated method color bug (OC-1480)
* Fix selected nodes with ctrl are not movable together (OC-1485)
* Plus icon from initial node disappears (OC-1496)
* Fix an error when using template from service portal (version 2.1) (OC-1504)

4.8.4
========

:Date: June 8, 2026


Fixes
--------

* Fix [null] reference bug (OC-1434)

4.8.1
========
 
:Date: March 24, 2026

Features
--------
* Update required data (OC-1359)

Fixes
--------
 
* Operation Issue (OC-1352)
* Enhancement Issue (OC-1355)
* Fix changelog sql (OC-1357)
* Fix tour bug in dialogs (OC-1346)


4.8
========
 
:Date: March 12, 2026

Features
--------
* Sleeker and clearer user interface
* Connection history
* Password reset
* Dashboard widget for connection and system overview

Fixes
--------
 
* Execution code optimization and Refactoring (OC-1303)
* Get connectionId throws exception (OC-1324)
* Bug when replacing a template (OC-1142)
* Indexes are not displayed in the reference generator list (OC-1325)
* Fix Version History button bug in Connection List (OC-1332)


4.7.1
========
 
:Date: January 27, 2026
 
Fixes
--------
 
* Execution code optimization and Refactoring (OC-1303)
* Webhook is not supported in SplitString (OC-1305)
* Bug with LIKE operator (OC-1307)
* Check sequential executing of the conditions in the operator (OC-1311)
* Bug with Reference On Arrays (OC-1283)
* List Of Connectors (OC-1258)
* Bug with ContainsSubStr (OC-1314)

4.7
========

:Date: Dezember 17, 2025

Fixes
--------
* Fix if operator socket error (OC-1302)
* Show correct error during invoker Sync (OC-1301)
* Master Password should accept only ascii values (OC-1300)
* Fix Response Headers (OC-1299)
* Fix Test connection when license expired (OC-1298)
* Fix GraphQL master password (OC-1297)
* Fix endpoint editor (OC-1296)
* Test license when it is expired (OC-1295)
* Test GraphQL (OC-1294)
* In 4.7 I cannot add a connection from idoit to otrs (OC-1293)
* Check property exist for root payload (OC-1291)
* Fix Logo image fetched from SP (OC-1290)
* Invoker Files Reappear After Deletion (OC-1289)
* Copy Connection ‚Äì Original Connection Gets Broken (OC-1288)
* Remove old Jar files Manualy (OC-1287)
* Fix current schedule title position (OC-1285)
* Fix XMLView layout in Connection Editor (OC-1284)
* Array with two elements and ref doesn't work  (OC-1283)
* null values doesn't support (OC-1278)
* Fix scroll of request data in Body (OC-1275)
* Check test connection logs: empty loop operator (OC-1266)
* Bug fixing in v4.7 [Frontend] (OC-1265)
* Test Online License Management (OC-1253)
* Error during execution; wrong reference (OC-1245)
* application changelog function incorrectly for rename operation (OC-1244)
* masster-password space is not handled (OC-1243)
* Bug with slack response in Logs (OC-1232)
* RegEx or Like doesn't work with single quote (OC-1231)
* Polyglot as external service JAR (OC-1223)
* log-files endpoint refactoring (OC-1222)
* Fix Like and NotLike in IF operator (OC-1220)
* Fix RegExp in IF operator (OC-1219)
* Fix templates list during creating connection by template (OC-1218)
* Reference not Updated during migration (OC-1217)
* Add sorting in Connection and Schedules (OC-1216)
* Canonical names in application.yml file (OC-1214)
* Whitespace encode is not applied in url (OC-1209)
* Bug when exception occurred in JobExecutor class (OC-1208)
* Bug when running single Method XML (OC-1207)
* Wrong reference construction for XMLPath (OC-1206)
* Deny List doesn't take to account % and \n signs. (OC-1204)
* Bug When query param is not set or empty (OC-1203)
* Show full information for reference (OC-1185)
* Error when Comparing string that contains only digits. (OC-1173)
* Error when extracting direct reference (OC-1166)
* Template generated incorrectly in Support File. (OC-1165)
* Support enabling/disabling debug mode and improve UI feedback for missing logs. (OC-1135)
* Scheduler to investigate NoSuchFileException during execution. (OC-1134)
* Log structure changes (OC-1117)
* Create endpoint for Logs (OC-1116)
* Connector Partial Update (OC-1109)
* Master Password for Connector  (OC-1108)
* Meta Information Requests (OC-1098)
* Unit Tests for Parsers & Trackers (OC-1092)
* Implement Trackers for Scope Blocks (OC-1088)
* Track Execution Context (OC-1087)
* Implement Log Parsers (OC-1086)
* Implement Dispatcher (Router) (OC-1085)
* Define Core Interfaces (OC-1084)
* WebSocket Refactor (OC-1067)
* Template Migrator (OC-1066)
* Validate YAML changellog (OC-1061)
* Current scheduler is Empty (OC-1059)
* Disable Logging When Executing with Support File (OC-1049)
* Implement Support File Storage Limit per Connection (OC-1048)
* Add WebSocket Notification for Support File Creation (OC-1043)
* Handle Missing Connection in Support File (OC-1042)
* Enhance Support File Handling and WebSocket Notifications (OC-1039)
* Bug when execution connection with Masking (OC-1031)
* Support new and old structure in Operators. (OC-1030)
* Added ui object in Connection (OC-1029)
* Bug when Saving Connection (OC-1028)
* Extend/Improve Documentation (OC-1004)
* Manual Support File Download (OC-1002)
* Automatically Collect Support Files on Error (OC-1001)
* Infrastructure and Configuration of Support File (OC-1000)
* AllowList is not working with integers. (OC-999)
* GraphQL is not working (OC-996)
* Handle  old Direct References. (OC-995)
* Get All Responses of a Method. (OC-988)
* Operation body doesn't support ARRAY type. (OC-978)
* OperatorEnum Class (OC-976)
* Attached Files or Download Link (OC-974)
* Customizable Data Masking in Logs [Backend] (OC-950)
* GraphQL is missing when executing (OC-945)
* Fix category filter using paginator (OC-916)
* Check timeout in test connection execution (OC-915)
* Support new arrays from jsonPath (OC-912)
* Header/status/body in direct refs (OC-909)
* Extend if conditions with OR and AND operators in nested brackets [Frontend] (OC-906)
* Saving settings from connection editor in database (OC-905)
* Support Different Programming Languages [Backend] (OC-895)
* Support multiple fail and success responses  (OC-893)
* Remove zip and jar files  (OC-871)
* Log order is broken (OC-870)
* Content Type is not defined for hal+json (OC-867)
* set current item after remove item (OC-855)
* Optimize UI Logs in the Frontend for API Calls and Implement Lazy-Loading Structure (OC-845)
* Test Connection not removed (OC-835)
* Cascade delete when invoker removed (OC-793)
* "Undo" function for partial update/save  (OC-774)
* Api Converter for swagger 2.0 (OC-762)
* Merge with the backend (OC-742)
* Replace template during import (OC-694)
* Add group with image fails and missing update icon (OC-590)
* Implement an enhancement for webhook variables (OC-411)


4.6.1
========

:Date: October 31, 2025

Features
--------
* Implement endpoint for online services

Fixes
--------
*  Request Data not Updating (OC-1251)
*  Error during execution, wrong reference (OC-1245)
*  Replace themeSync value to onlince service status (OC-1250)


4.6
========

:Date: October 25, 2025

Features
--------
* UI-Logs
* Multi-Language support
* Smart Sync

Fixes
--------
*  Delete old log files by executionId (in case of dropping DB) (OC-1212)
*  Template generated incorrectly in Support File (OC-1165)
*  Fix link in Update Assistant (OC-1142)
*  Fix delete reference bug (OC-1070)
*  Fix hmac bug (OC-1097)
*  Fix enhancement for xml responses (OC-1104)
*  Test duplicate connection feature (OC-1107)
*  Saving an aggregator adds duplicate comments (OC-1119)
*  Fix InputSelect options bug (OC-1126)
*  Test duplicate connection feature (OC-1107)
*  Add wildcard property for reference generator (OC-1158)


4.5.1
========

:Date: August 22, 2025

Fixes
--------
*  Fix delete reference bug (OC-1197)
*  Invoker Sync does not work (OC-1192)
*  Fix error message (OC-1191)
*  Fix reference for param as an object (OC-1188)
*  Show full information for reference (OC-1185)
*  Integrate Copy to Clipboard button for Logs (OC-1184)
*  Error when Comparing string that contains only digits (OC-1173)
*  Fix dependency check during D&D for operators (OC-1171)
*  Update headers (OC-1170)
*  Error when extracting direct reference (OC-1166)
*  Template generated incorrectly in Support File (OC-1165)


4.5
========

:Date: June 6, 2025

Features
--------

* Support file generation
* Field mapping in the request header
* Operators with AND and OR support
* Connector setting protected by master password

Fixes
--------

* AllowList is not working with integers (OC-999)
* Check counter of the operation usage (OC-992)
* Saving an aggregator adds duplicate comments (OC-1119)
* API-Request body doesn't support ARRAY type (OC-978)
* Error: Enhancement Not Found (OC-998)


4.4
========

:Date: March 17, 2025

Features
--------

* Extra-Ops integration

Fixes
--------

* Triggers from old scheduler has disappeared (OC-964)
* Current scheduler is Empty (OC-1059)
* Fix bug with drag and drop in connection editor (OC-932)
* Error when downloading changelog.rst file (OC-920)
* GraphQL is missing when executing (OC-945)


4.3
========

:Date: February 14, 2025

Features
--------

* Security-Update! Backend routing through endpoint /api instead of port 9090
* i-doit OTRSC AddOn extended. Now supports KIX
* Package extension. DEB package now supports Apache2 web server

Fixes
--------

* Fixed a bug in pagination when property nextLink is missing (OC-963)
* Fixed a bug where AllowList is not working with integers (OC-999)
* Fixed a bug when reading MacAddress in license management (OC-994)
* Fixed a bug when opening api documentation in swagger (OC-1004)


4.2
========

:Date: November 19, 2024

Features
--------

* Licence Management integration
* LDAP Integration (AD and OpenLDAP)
* Multi-factor authentication with TOTP

Fixes
--------

* GraphQL is missing when executing (OC-945)
* Webhook Bug when executing Connection (OC-947)
* Error in pagination when property nextLink is missing (OC-963)
* Fix bug with drag and drop in connection editor (OC-932)
* Error when downloading changelog.rst file (OC-920)
* CHAR in property name(OC-948)


4.1
========

:Date: July 11, 2024

Features
--------

* Support of the paginator functionality
* Webhook GET and POST requests support for loop and if operators
* Grouping of connection and schedule entries
* Cancellation of an executed connection from the UI

Fixes
--------

* api operation is not saved when the request body is an array (OC-623)
* wrong data type in api operation (OC-625)
* field value is not loaded on the connector page (OC-629)
* URL is constructed incorrectly (OC-861)
* Type of Object is not correct (OC-868)
* Bug appeared when getting xml response from Ivanti (OC-751)


Major Relase :loudspeaker:
========


4.0
========

:Date: June 05, 2024

Features
--------

* MongoDB support
* Redesign of Update Assistant
* Quick connection generator
* Extend installation types to DEB, RPM, Docker and Ansible
* Data encryption of connector information


Fixes
--------

* Error appears when i tried to add an invoker (OC-631)
* operator regex is not supported (OC-796)
* Cant add a slack notification (OC-782)
* When we build payload we need take to account type and format of the fields and correspondingly create fields (OC-646)
* If an endpoint does not exist then throw corresponding exception (OC-712)
* Converter Add MimeType (OC-805)


3.2.1
========

:Date: March 19, 2024

Features
--------

* Handling Pagination Data

Fixes
--------

* Bug in communication check function (OC-733)
* LIKE operator in If condition not working (OC-795)
* Rename SSL Switch (OC-799)
* Loop / SplitString not working (OC-797)
* operator regex is not supported (OC -559)
* Converter Add MimeType (OC-805)


3.2
========

:Date: October 20, 2023

Features
--------

* Data Aggregator
* Extended Notification Type: added slack and teams support
* New Connection Panel for actions
* Animation tutorial
* Shortcuts for connection editor
* Invoker synchronization for connection
* Delete reference option in method's body
* Added legends for references in methods' body
* Protection from auto log out when the session is expired

Fixes
--------

* Add invoker with empty operations (OC-665)
* Delete of selected templates (OC-670)
* Saving methods' headers (OC-734)
* Proxy bug (OC-758)

|
3.1.2
========

:Date: Juli 27, 2023

HotFix
--------

* add proxy feature (OC-636)

|
3.1.1
========
:Date: June 23, 2023

HotFix
--------

* i-doit->OTRS "config item create/update" doesn't work (OC-616)

|
3.1
===
:Date: April 26, 2023

Features
--------

* Update from Java 8 to Java 17 (latest lts version)
* Update from Neo4j 3.5 to Neo4j 5.6 (latest lts version)
* Update from Spring Boot 2.0 to Spring Boot 3.0 (latest lts version)
* Connection Editor improvements:
* Show connection logs on the web interface
* Added test run
* Allow changing size of items
* Saving connection on fullscreen
* Copy methods with dependencies to duplicate them
* Move methods or operators with automatic dependency checking
* Show label instead of api method name in the reference browser
* Service Portal new features:
* CSV Generator to easily generates/manage your own CSV-Invoker files
* Sends automatic notifications when subscription is extended

Connector
---------

* RedmineCRM
* Dell Warranty Check
* StarFace
* Weclapp


Fixes
-----

* js error in developer tools (OC-483)
* clicking on external apps doesn't work (OC-533)
* themes from service portal are not synced to opencelium (OC-557)
* cant update a connection (OC-563)
* after login into opencelium a git error appears in logs (OC-565)
* waiting to long to get connections on frontend (OC-566)


Major Release :loudspeaker:
============

|
3.0
===
:Date: October 25, 2022

Features
--------

* New Service Portal
* Marketplace to get all invoker and business template files
* Service Center to create ticket requests
* Api converter to generate invoker files from openapi or wsdl files

Connector
---------

* Matrix42
* phpIPAM
* Baramundi Management Suite
* Tenable
* Xen Orchestra
* Work4all

Fixes
-----

* Problems saving a connection (OC-476)
* Error updating scheduler (OC-485)
* There was a problem trying to download a template (OC-473)
* js error in developer tools (OC-483)

|
2.4
===
:Date: July 22, 2022

Features
--------

* Gravatar support
* Inline editor function
* Offline mode
* Add marketplace for service portal

Fixes
-----

* error after using inline editor (OC-477)
* duplicate template (OC-475)
* could not save connection after deleting field binding (OC-476)
* session expired appeared when try to download a template (OC-473)
* error during creating a field (OC-468)

|
2.3
===
:Date: June 21, 2022

Features
--------

* Manage own CI theme on service portal
* Support multi-step authentication
* OAuth2 support for service portal

Connector
---------

* JDisc Discovery
* CheckMK 2
* OpenManage Enterprise
* Adaxes

Fixes
-----

* scheduler add error (OC-459)
* scheduler update error (OC-460)
* template delete error (OC-461)

|
2.2
===
:Date: April 14, 2022

Features
--------

* Support POST Request for webhooks
* Enable/disable SSL verification for connectors
* Manage connection timeouts for connectors


Connector
---------

* Jira Insight

Fixes
-----

* ssl_verify error (OC-435)
* can't save the template (OC-444)
* increment index on arrays in xml (OC-440)
* new invokers and templates are available (OC-443)
* new frontend engine had some issues (OC-438)
* error during updating a connector (OC-439)

|
2.1
===
:Date: January 18, 2022

Features
--------

* Enable/disable logs for a job
* Duplicate connections
* Duplicate business templates
* Edit business templates

Fixes
-----

* Image is deleted (OC-425)
* API Operation didn't execute correctly with the fields defined in the invoker file (OC-417)
* Layout problems when deleting a connection (OC-419)
* Starting a job (OC-424)
* When you update a job, it is automatically activated (OC-423)


Major Release :loudspeaker:
============

|
2.0
===
:Date: October 1, 2021

Features
--------

* New web interface 2.0
* New Connection Editor 2.0
* New Notification Service
* Improved menu tree
* Job Crontab Generator

Connector
---------

* FreshDesk
* Redmine
* SAP Solution Manager
* SAP Business One
* Jira Service Desk
* Jira Asset

Fixes
-----

* Connection crashed after making some changes (OC-341)
* Json tool could not add new property in old connection layout (OC-364)
* Layout problems when deleting a connection (OC-384)
* Wrong position of the title from dashboard widget (OC-362)

|
1.4
===
:Date: Mai 19, 2021

Features
--------

* Add dashboard widget
* Add update assistant
* Add new operator allow/deny list
* Add params in webhook
* Add tool opencelium-addon for i-doit
* Add tool apiextension for otrs/znuny/otobo
* Add tool webservice configuration for otrs/znuny/otobo

Fixes
-----

* Creates a white method what could not use (OC-299)
* Wrong syntax generated on a query by using ref generator (OC-330)

|
1.3
===
:Date: November 30, 2020

Features
--------

* Supporting xml as a content-type
* Template converter. Converts old templates to newer version
* Adding a draft function to restore connections
* Adding operator "PropertyExists" and "PropertyNotExists" in connection editor

Fixes
-----

* Added property "sessionTime" when generating token (OC-257)
* Fixed bug where liquebase throw an exception (OC-257)
* Fixed bug in TooltipFontIcon (OC-160)

|
1.2
===
:Date: July 8, 2020

Features
--------

* Send method test calls in connection view
* Managing notifications for a job (PRE/POST/ALERT)

Connector
---------

* Jira
* Bitbucket
* Trello
* PRTG Network Monitor
* Aruba Clearpass
* CSV2API
* DB2API

Fixes
-----

* Sorting of the items in Connection (Add/Update) is wrong if the amount is more than 10 (OC-238)
* Minimize(maximize) animation works not stable in Connection (Add/Update) (OC-239)
* The removing of last item in the subtree of Connector does not work correctly in Connection (Add/Update) (OC-240)
* Update from v1.0 to v1.1 (OC-241)
* Scheduler saving (OC-250)
* Backend creates job even crontab entered wrong (OC-251)
* Fix bug when updating connector with null value of image property (OC-258)

|
1.1
===
:Date: April 7, 2020

Features
--------

* Send method test calls in connection view
* Managing notifications for a job (PRE/POST/ALERT)

Connector
---------

* Azure
* Sensu
* OpenNMS
* CheckMK
* AWS

Fixes
-----

* Execute several jobs doesn't work (OC-226)
* Connection get error via notification (OC-206)
* No kibana link was created after triggering a job (OC-189)
* Connection get error via notification (OC-189)
* Scheduler saving (OC-250)
* First execution job will not be updated on scheduler view (OC-225)


Major Release :loudspeaker:
============

|
1.0
===
:Date: February 1, 2020

Connector
---------

* i-doit
* Zabbix
* Icinga2
* OTRS/Znuny/OTOBO
