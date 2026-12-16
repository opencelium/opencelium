######################
OpenCelium 5.3.1
######################

OpenCelium is an integration platform: you connect APIs, move and enrich data
between them, and control the whole flow from a browser.

This documentation is organised by what you are trying to do.

**New here?** Start with :doc:`start/introduction` for the ideas, then
:doc:`start/first-workflow` builds a working integration end to end. Inside the
application, the :doc:`guided tours <start/guided-tours>` do the same hands-on.

**Coming from 5.2?** :doc:`start/whats-new-5-3` covers global variables, the
request and script playgrounds, the workflow check with its Problems panel, the
schedule calendar and notifications as a workflow step — and the defaults that
changed on upgrade.

**Already on 5.3?** :ref:`whats-new-5-3-1` lists what the 5.3.1 bug fix and
security release changes.

**Coming from 5.1?** :doc:`start/whats-new-5-2` covers onboarding, field links,
the minimap, safer deletes, multi-select and the JSON editor — and the renamed
interface terms (*API definition*, *jump*, *transformation*).

**Coming from 5.0?** :doc:`start/whats-new-5-1` covers the 5.1 editor features —
jumps, debug mode, undo/redo, change history and comment boxes.

**Upgrading from 4.x?** Read :doc:`start/upgrade-to-5` first — workflows replaced
connections, and two ``application.yml`` keys moved.

**Looking for how to do one specific thing?** The *How-to guides* in the sidebar
are task-oriented recipes; :doc:`guides/build-a-workflow` is the usual entry
point.

**Need exact values, fields or endpoints?** The *Reference* section has them —
for example :doc:`reference/configuration` and :doc:`reference/api`.

**Running the server?** See :doc:`operations/requirements` and
:doc:`operations/updating`.

**Found a security issue?** Please report it privately to
``security@opencelium.io`` — see :doc:`about/security` for what to include and
how coordinated disclosure works.

.. toctree::
   :caption: Get started
   :maxdepth: 2

   start/introduction
   start/install
   start/first-workflow
   start/guided-tours
   start/whats-new-5-3
   start/whats-new-5-2
   start/whats-new-5-1
   start/upgrade-to-5

.. toctree::
   :caption: Concepts
   :maxdepth: 2

   concepts/workflow-model
   concepts/connectors-and-invokers
   concepts/data-mapping
   concepts/execution

.. toctree::
   :caption: How-to guides
   :maxdepth: 2

   guides/build-a-workflow
   guides/branch-and-loop
   guides/global-variables
   guides/trace-field-links
   guides/skip-steps-with-joints
   guides/call-any-api
   guides/chain-workflows
   guides/annotate-a-workflow
   guides/undo-and-history
   guides/edit-as-json
   guides/schedule-and-notify
   guides/send-notifications
   guides/check-a-workflow
   guides/debug-a-workflow
   guides/request-playground
   guides/script-playground
   guides/reuse-with-templates
   guides/users-and-permissions
   guides/configure-the-system

.. toctree::
   :caption: Reference
   :maxdepth: 2

   reference/screens
   reference/command-palette
   reference/operators
   reference/configuration
   reference/permissions
   reference/shortcuts
   reference/api

.. toctree::
   :caption: Operations
   :maxdepth: 2

   operations/requirements
   operations/install-packages
   operations/updating
   operations/backup-and-restore
   operations/monitoring
   operations/troubleshooting

.. toctree::
   :caption: Integrations
   :maxdepth: 2

   integrations/idoit
   integrations/otrs
   integrations/db2api
   integrations/csv2api

.. toctree::
   :caption: About
   :maxdepth: 1

   about/security
   about/license
   about/sources

.. toctree::
   :caption: Elsewhere
   :maxdepth: 1

   Website <https://opencelium.io>
   Service Portal (subscribers) <https://service.opencelium.io>
   Video tutorials <https://www.youtube.com/playlist?list=PLh_5t7kd2fySIqh6XxCB94lGXvU5lXbQ4>
   Webinars <https://www.youtube.com/playlist?list=PLh_5t7kd2fyScueyWSRhOn16acRFEBmgO>
   Downloads <https://packagecloud.io/becon/opencelium/>
   Source <https://github.com/opencelium/opencelium/>
