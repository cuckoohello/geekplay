# Submitting a problem report

Open **Head unit check > Export session logs > Report a problem**. Enter a problem description and,
if you would like a reply, a contact email. Select **View** to see the session log that will be
attached. GeekPlay attaches at most 64 KiB from the most recent identifiable session in the
sanitized export. If the log has no reliable session boundary, the report can still be submitted
without that attachment. The other export options still use the complete retained log export.

Reports are only sent after you select **Submit report**. A failed request keeps the form open for
manual retry. A successful submission shows a report number. Neither the report nor the email is
linked to usage statistics. The email is available to the maintainer for a manual reply only.

For troubleshooting and abuse investigation, reports can include the source IP provided by
Cloudflare. It stays with the problem report and is omitted from the receipt. Daily usage uploads
record their own source information separately. The report entry is available in builds configured
with a diagnostic reporting endpoint. [Usage statistics and privacy](usage-statistics.md)
