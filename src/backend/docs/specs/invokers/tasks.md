# Invokers: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

## Task 1: feat(core): upload invoker xml files and read an invoker by its key
- **Criteria:** INV-01 (the test of INV-01.4 is in task 3), INV-07
- **Read:** plan: Approach, Modules and packages, Interfaces and contracts, plan decisions 1, 2, 4, 5, 6; architecture: 3.4, 6.3, 6.4, decisions 15, 16, 19, 22, 36, 37
- **Function:** An OpenCelium user uploads 1 or more XML invoker files and gets the upload result with the new invoker keys. The owner reads each invoker by its key as its JSON form.
- **Tests:** InvokerStorageMappingTest (unit), InvokerFormatCoverageTest (unit), InvokerUploadIntegrationTest (full application), InvokerReadIntegrationTest (full application)
- **Hand test:** 1. Start the core jar on a scratch MongoDB and get a session JWT of the admin with curl. 2. Upload 2 example invoker files to `POST /api/invokers` as a multipart request. 3. Send `GET /api/invokers/{key}` with each key of the upload result. 4. Each file gives `created`, and each read gives the JSON form of its file.
- **Size:** approximately 500 lines. Above the target of 400: the storage mapping and the repository have no user without the upload, and the read is their smallest second user.
- **Depends on:** nothing
- **Status:** in work

## Task 2: feat(core): report invalid invoker files and refuse uploads over a limit
- **Criteria:** INV-02, INV-04 (the tests of the ZIP limits are in task 3)
- **Read:** plan: Interfaces and contracts (the error codes), plan decision 6, Risks; architecture: 6.4, decisions 19, 23, 37
- **Function:** An upload keeps the valid files and gives `invalid` with the errors for each other file. An upload that breaks a limit gets its error response, and core keeps nothing.
- **Tests:** InvokerUploadIntegrationTest (full application), InvokerUploadLimitsIntegrationTest (full application on a random port with Tomcat)
- **Hand test:** 1. Upload 1 valid and 1 incorrect invoker file in 1 request. 2. Upload 101 invoker files in 1 request. 3. Upload a file of 21 MB. 4. The first upload keeps 1 invoker and lists the errors; the others give 400 and 413.
- **Size:** approximately 200 lines
- **Depends on:** task 1
- **Status:** open

## Task 3: feat(core): upload invoker files in a zip file
- **Criteria:** INV-01.4, INV-04 (the ZIP limits)
- **Read:** plan: Interfaces and contracts (the upload reader, the error codes), Risks; architecture: decision 19
- **Function:** An OpenCelium user uploads 1 ZIP file, and core reads each invoker file in it. The file name of each item is the path in the ZIP file.
- **Tests:** InvokerUploadReaderTest (unit), InvokerUploadIntegrationTest (full application)
- **Hand test:** 1. Make a ZIP file of a folder with 3 invoker files, 1 text file and 1 hidden file. 2. Upload it to `POST /api/invokers`. 3. Upload an encrypted ZIP file. 4. The first upload gives 3 items with their paths; the second gives 400.
- **Size:** approximately 250 lines
- **Depends on:** task 2
- **Status:** open

## Task 4: feat(core): number a used invoker name and replace an invoker
- **Criteria:** INV-03
- **Read:** plan: Interfaces and contracts (the document, the indexes), plan decision 3, Risks; architecture: 6.9, decisions 16, 25, the open decision on the indexes in the cloud mode
- **Function:** An upload of a name that the owner already uses gives a new name with a number and the warning `name-in-use`. With `replace=true`, the upload replaces that invoker and keeps its key.
- **Tests:** InvokerNamesTest (unit), InvokerReplaceIntegrationTest (full application)
- **Hand test:** 1. Upload the same invoker file 2 times. 2. Upload it again with `?replace=true`. 3. The second upload gives the name with `_2` and the warning; the third gives `replaced` with the first key.
- **Size:** approximately 200 lines
- **Depends on:** task 1
- **Status:** open

## Task 5: feat(core): list the invokers of the current owner
- **Criteria:** INV-06
- **Read:** plan: Interfaces and contracts, plan decisions 4, 5; architecture: decisions 7, 16, 36
- **Function:** `GET /api/invokers` lists the invokers that the OpenCelium user owns, with the username of the owner. The invokers of another OpenCelium user are not in the list.
- **Tests:** InvokerListIntegrationTest (full application), UsernameLookupIntegrationTest (full application)
- **Hand test:** 1. Make a second local OpenCelium user and get its session JWT. 2. Upload 2 invoker files as the admin and 1 as the second user. 3. Send `GET /api/invokers` as the admin. 4. The list holds only the 2 invokers of the admin, in the order of their names.
- **Size:** approximately 150 lines
- **Depends on:** task 1
- **Status:** open

## Task 6: feat(core): download an invoker as its xml file
- **Criteria:** INV-05, INV-08 (the tests of INV-08.1 and INV-08.2 are in task 7), INV-09 (the test of INV-09.3 is in task 7)
- **Read:** plan: Approach, Modules and packages, Test strategy, plan decision 1; architecture: decision 37
- **Function:** `POST /api/invokers/download` with 1 invoker key gives the XML file of the invoker. The file has equal content with the uploaded file.
- **Tests:** InvokerXmlWriterTest (unit), InvokerRoundTripTest (unit, XMLUnit), InvokerFormatCoverageTest (unit), InvokerDownloadIntegrationTest (full application)
- **Hand test:** 1. Upload an example invoker file. 2. Download it with `{"keys": ["<key>"]}`. 3. Download an unknown key. 4. The first download has equal content with the file; the second gives 404 and names the key.
- **Size:** approximately 450 lines. Above the target of 400: the invoker writer has no smaller user than the download of 1 invoker.
- **Depends on:** task 4
- **Status:** open

## Task 7: feat(core): download many invokers as a zip file
- **Criteria:** INV-08, INV-09
- **Read:** plan: Interfaces and contracts (the error codes), Risks; architecture: decisions 15, 19, 23
- **Function:** A download of 2 or more invoker keys, or of all invokers, gives the ZIP file `invokers.zip`. A download of all invokers without an invoker gives 404.
- **Tests:** DownloadFileNamesTest (unit), InvokerDownloadIntegrationTest (full application)
- **Hand test:** 1. Upload 3 invoker files, 2 of them with the names `a/b` and `a:b`. 2. Download with `{"all": true}`. 3. Unpack the ZIP file. 4. The ZIP file holds 3 XML files, with `a_b.xml` and `a_b-2.xml`.
- **Size:** approximately 180 lines
- **Depends on:** task 6
- **Status:** open
