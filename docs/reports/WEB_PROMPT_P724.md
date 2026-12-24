# Web prompt: P724 (Create manager on the job form)

Paste into a web session. Android found it while finishing the job form on rulebook 1.165.0. Android known issue #726.

On the iPhone, Create project, Create small works and Edit job have a "Create manager" button beside the managers. It asks for a first and last name, email, mobile, trade, department and notes, then:

- writes a whole new `organizations/{org}/managers/{id}` row, built in Swift (`CreateManagerView`, `OperativeStore.addManager`);
- tells the admins "New Manager Created" (`manager_created`), also in Swift.

The rulebook has neither. It has `managerRowWriteFields` for a change to a manager who is already there, and nothing for a new one. The website's manager form builds its own, different document. Android has left the button out.

**It also leads nowhere.** `jobManagerCandidates` offers only people with an active account who have signed up. A manager made with this button has a `managers` row and no account, so they never appear in the list the button sits beside, and nobody can put them on the job.

Please ask the owner first:

1. Should "Create manager" on the job form go, on the iPhone too? Or should it open Add user, which sends the invite, so the person can be chosen once they have signed in?

Only if it should stay as it is:

2. A function for the new row, for example `managerCreateDocument`, in the RULEBOOK section 1 create-document form, with which fields are required, how they are trimmed, and what is stored for an empty department and notes. Firestore's rules let a manager create the row only without pay fields.
3. `managerCreatedNotices`: who is told, the words, and the row's id.
4. What the job form shows for a manager with no account, since the list cannot offer them.

For each: the function, the contract samples and the rulebook version, so all three apps can take it together.
