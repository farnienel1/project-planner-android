# Web prompt P972: the words for a wholesaler's contact that a save would leave out, in the rulebook (after launch)

For a website session. The website and Android already refuse such a save; this lets all three apps say why in the same words.

`lib/canonical/operationsDocuments.ts` `wholesalerFields` leaves out a contact without a name or an email beside a complete one. Since 1.203.0
the website asks it about one contact at a time before it saves, and refuses in words that name the contact ("Add an email for Joe, or remove
that contact."). That loop and those words are in `lib/wholesalers/contactRefusal.ts` (`wholesalerContactRefusal`), not in the packed script.
Android (`WholesalerEditor.build`, known issue #2000) asks the same question the same way, but has only the rulebook's general sentence,
`WHOLESALER_CONTACT_REQUIRED_MESSAGE` ("Add at least one contact with name and email."), shown in that contact's row. The iPhone's editor
still leaves the contact out without a word.

Wanted, JSON in and JSON out:

1. `wholesalerContactRefusal({ input, storedContacts, context })` → `{ contactId, message } | null`, with the arguments `wholesalerFields` takes:
   the first contact with something typed in it that the save would leave out, and the website's words of today. Null when the save keeps them all;
   a wholly empty contact is never named. "or remove that contact" only while there is more than one.
2. `lib/wholesalers/contactRefusal.ts` calls it; its tests stay as they are.
3. Contract cases: a new contact with no email; one with no name; one with only a phone; a stored contact's email cleared; a contact stored without
   an email from before (null); a wholly empty row (null); the only contact.
4. For the iPhone: `WholesalerEditorSheet.save` asks it before `saveWholesaler` and shows the message.
