.. _guide-configure-system:

##########################
Configure the system
##########################

.. contents::
   :local:

Since 5.0 ``application.yml`` can be edited from the interface, so a configuration
change no longer needs shell access. The full key reference is
:doc:`../reference/configuration`.

Open it
=======

**License & System → System Configuration** (admin menu, ``Alt+M``). The
palette equivalent is ``update system-config``.

The page requires the **master password**. If none is configured it says so; set
``opencelium.connector.master-password`` in the file directly and restart, then the
UI is available for everything else.

.. image:: ../img/admin5/OC5_system-config-tree.png
   :align: center
   :width: 1000

How the editor works
====================

The file is a tree of nodes, each with a path, a value and a status.

* **Checkbox = active or commented out.** Unticking a node comments it out on save;
  ticking uncomments it. The change **cascades**: disabling a section disables its
  contents, enabling a nested key enables the parent keys it needs, and disabling
  the last active child of a section comments the section out too.
* **Comments are preserved.** Nodes whose YAML carries a comment show an info icon —
  hover it. This is how the inline documentation of ``application_default.yml``
  stays available in the UI.
* **Secrets are masked.** Passwords and tokens are not sent to the browser in
  clear; type a new value to replace one.
* **Search** filters by field name. *Expand all* / *Collapse all* fold the tree.
* **Reset** discards your edits and reloads from the server.

.. warning::
   Changes are written immediately but take effect only after a **restart**. The
   page shows a *Restart required* notice after saving.

Backups
=======

Every write is backed up first, to ``<file>.bak.<epochMillis>``. Location and
retention are themselves configuration:

.. code-block:: yaml

   opencelium:
     config:
       backup:
         directory: runtime/backup/application
         keep: 10

These are convenience snapshots. For real backups see
:doc:`../operations/backup-and-restore`.

Which file the page edits
=========================

The page always reads and writes the ``application.yml`` the backend was
started with — the same file Spring loads and the startup configuration
migration updates. On a standard installation that is
``src/main/resources/application.yml`` below the backend's working directory
(``/opt/opencelium/src/backend`` with the shipped service), so nothing needs to
be configured.

If you keep ``application.yml`` somewhere else, set the environment variable
``OPENCELIUM_CONFIG_FILEPATH`` to its absolute path for the service. The page,
Spring and the migration then all use that file. The lookup order and an
example for systemd are in :ref:`ref-config-file`.

If the file is not on disk, the page shows an error that names the path it
looked for and ``OPENCELIUM_CONFIG_FILEPATH``. There is no fallback to the copy
inside the application any more.

.. versionchanged:: 5.3
   The ``opencelium.config.file-path`` key is gone. The page no longer has its
   own setting for the file; it follows ``OPENCELIUM_CONFIG_FILEPATH`` (new in
   5.3) like the rest of the backend. A ``file-path`` key left in an existing
   ``application.yml`` is ignored and can be deleted.

Editing a single value from the palette
=======================================

``system config <query>`` searches the configuration and edits one value in place —
quicker than the full page when you know what you are changing.

Editing the file directly
=========================

Still perfectly valid:

.. code-block:: sh

   /opt/opencelium/src/backend/src/main/resources/application.yml
   systemctl restart opencelium

Use this for the master password itself, and whenever the UI is not reachable.
If you keep the file elsewhere, edit the file ``OPENCELIUM_CONFIG_FILEPATH``
points at.

Key for secret global variables
===============================

.. versionadded:: 5.3

Secret :doc:`global variables <global-variables>` are encrypted with
``opencelium.global-variable.secret-key`` (or the environment variable
``OPENCELIUM_GLOBALVARIABLE_SECRETKEY``, which takes precedence). Set it to a
long random string **before the first secret is saved**: when it is empty, a
built-in key is used that is the same on every installation. There is no key
rotation — after a change every secret has to be entered again. See
:ref:`ref-config-global-variable`.

Appearance
==========

The **UI** entry (``/ui/config``) holds the theme, stored per user. The palette
equivalent is ``ui theme``. Light and dark are supported everywhere, including the
workflow canvas and the log viewer.
