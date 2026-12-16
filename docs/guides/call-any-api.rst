##################
Call any API
##################

.. contents::
   :local:

You do not always want to write an API definition. 5.0 gives you two ways around it, plus
first-class GraphQL and XML support.

A one-off REST call
===================

Add a step with **Add HTTP Request**. You get a step with no API definition and no
connector, where you supply everything:

* the **HTTP method**, from a selector,
* the **URL**, which accepts references directly in the field,
* **headers**,
* the **body**.

Use it for an endpoint you call once, or a service too small to justify an API definition.

.. note::
   The trade-off: an API definition is reusable, self-documenting, gives you the
   connector health check, and can describe pagination. A simple HTTP request
   gives you none of that. If you find yourself adding the same raw call to
   several workflows, write an API definition instead —
   :doc:`../concepts/connectors-and-invokers`.

GraphQL
=======

Open a step's **Body** and choose the GraphQL editor. It is GraphiQL-based, with
schema autocomplete on ``Ctrl+Space``. The **Variables** tab holds the variables
stored with the step.

The schema and every query you run in the editor go **through the backend**, the
same way as in the :doc:`request-playground`: the backend takes the step's URL
and headers, fills in the connector's credentials and runs the connector's login
if it has one. Credentials never reach the browser, and no master password is
needed. A login token is reused for later calls and fetched once more when the
API refuses it.

A **mutation** changes data in the connected system, so the editor asks first —
*Run this mutation?* — and sends it only if you confirm. Queries and the schema
load run without asking.

.. warning::
   Only the query in the **active tab** runs when the step executes. Tabs are
   named after the query's operation name, so anonymous queries all show as
   ``<untitled>`` — name your operations if you keep several tabs.

References are resolved **only in the variables**. The query text is sent
exactly as written, so a selection such as ``{ url token }`` is not mistaken for a
reference. Pass dynamic values as GraphQL variables.

The body and header dialogs have a **maximize** button next to the close button,
which gives the editor the whole window.

.. versionchanged:: 5.3
   The editor no longer needs the master password and no longer logs in from the
   browser; schema load and queries are sent by the backend with the connector's
   credentials. Mutations need a confirmation. References inside the query text
   are no longer resolved.

XML
===

XML bodies have a tree view plus a raw XML view. Tags, text values and attributes
are edited in their own dialogs.

The request is sent as the body is stored: every attribute (namespace
declarations included) on its element in the stored order, element prefixes,
element order and empty elements. References in attributes are resolved as well.

The editor checks the XML while you type and refuses what cannot be sent:

* exactly one root element; the ``<?xml …?>`` declaration is not stored,
* valid element names, and no reserved names,
* no text next to child elements (mixed content),
* elements with the same name must follow each other,
* a maximum nesting depth.

Element and attribute names that come from referenced data are checked too, so
data cannot add markup to the request.

For references into an XML response, type ``@`` to get the attributes of a tag.

.. versionchanged:: 5.3
   Attributes, prefixes, element order and empty elements are sent as stored;
   before, some of them were lost. Bodies saved by older versions are read as
   they are.

Reading the response
====================

Whatever the format, **Show Response** in the node context menu holds the response
definition — body, header and status — which is what the reference generator
offers to later steps.
