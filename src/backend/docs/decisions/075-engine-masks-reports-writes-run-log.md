# 75. The engine masks each report and writes the run log during the run. Core stores the run log in the database of the tenant, and the browser pulls the live data

*(Extends decisions 4, 7, 14, 16, 64, 70 and 73. Changes the clause of decision 8 on the live WebSocket stream. Changes the clause of decision 12 on the debugger. Closes a part of the open decision "ACL detailed design": masked logs.)*

*Why:* A run log that the engine makes only at the end of a run does not exist after the loss of a worker. A stream that core pushes to each browser must have rules for many reports, for a slow browser and for more than 1 core instance. A read from the database needs none of these rules.

- **The reports.** The engine makes the reports of each step of a run. Each report has a number in its run, and core stores a report 1 time.
- **Masked in the engine.** The engine masks each report before the report leaves it. A report shows no secret. The masking rules of the workflow hide other values, and a rule that the engine cannot apply removes the body.
- **During the run.** The engine writes the reports to its working file (decision 74) and sends them in blocks: through a call in the monolith, as events with workers. It encrypts each report in this file. A reader of the reports does not stop a run.
- **The storage.** Core stores the blocks of a run log as tenant documents (decision 16), and it takes the tenant from the run record. The facts of the steps and the data are 2 kinds of blocks. The data are the requests, the responses, the values of the fields, the start data, the global variables with their revision numbers, and the name of each connector. Core encrypts the blocks with the data (decision 14), because masking rules do not find all personal data. The facts stay readable for the filters of the run history.
- **The live view.** The browser asks core for the state of a run and for the reports that it shows. Core pushes no data of a run to a browser.
- **The debugger.** The debugger of the frontend replays the reports of a live run or of a stored run. The engine has no debugger.
- **The access.** View and Execute on the workflow give the facts. Edit gives the data, also without an access level on a connector or on a global variable.
- **A test run.** A test run goes the same path as each other run, also to a worker. Only its tester has access to it.

*(The life of a run log, its limits and the masking rules are in the spec of the feature. An external log tool stays possible behind the contract of the storage.)*
