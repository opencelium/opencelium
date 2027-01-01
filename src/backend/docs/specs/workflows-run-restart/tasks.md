# Workflows: the continuation of a run after a restart: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

## Task 1: feat(execution): keep the open runs in a working file
- **Criteria:** WRR-09. **Status:** done

## Task 2: feat(core): continue an open run after a restart
- **Criteria:** WRR-01, WRR-02, WRR-03, WRR-06. **Status:** done

## Task 3: feat(execution): continue a run inside a loop, a split or a retry
- **Criteria:** WRR-01 for an open LOOP, WRR-02 for `retry`, `continue` and `split`, WRR-09 for the calculated values. **Status:** done

## Task 4: feat(core): fail a run after its longest downtime
- **Criteria:** WRR-04, WRR-05, WRR-06 for another core instance. **Status:** done

## Task 5: feat(execution): fail a run that cannot continue
- **Criteria:** WRR-07, WRR-08
- **Read:** plan: Interfaces and contracts (the contracts of the engine, the number of crashes, the format numbers, the settings), Test strategy (the full disk, 1 damaged value, the format), Definition of done, decision 1; engine document: 3, 14; architecture: 6.4, decisions 24, 74, 78
- **Function:** A run that cannot continue fails with its cause, and core also starts with a damaged working file. The PR corrects the specs in the row "The last task" of the plan, section Definition of done.
- **Tests:** `CrashMarkTest`, `WorkingFileFormatTest`, `WorkingFileDamageTest`, `WorkingFileFullDiskTest`, `SavedRunsTest`, `RunIntakeTest` (unit); `RunCrashCountIntegrationTest`, `RunSavedDataIntegrationTest`, `RunFullDiskIntegrationTest`, `RunLimitSettingsIntegrationTest` (full application)
- **Hand test:**
  1. Set `runs.max-crashes` to 2. Start a workflow, and kill the process of core 2 times during the run.
  2. Start the workflow again, kill the process, change bytes of the working file, and start core.
  3. Put the data directory on a disk of 50 MB, start the workflow, and fill the disk.
  4. Start the workflow again, and then delete the files that fill the disk.
  5. Run 1 shows `too-many-crashes`. Runs 2 and 3 show `saved-data-not-usable`. Run 4 waits, and then it completes.
- **Size:** approximately 350 lines
- **Depends on:** task 4
- **Status:** in work
