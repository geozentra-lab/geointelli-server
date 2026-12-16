# Listing authority verification: research and MVP proposal (SCRUM-211)

Research for the product team. No code, migration or endpoint is added by this ticket.

**Question:** before a GeoZentra user publishes a home for sale and sets its asking price, how do we know that
this person owns the home or is allowed to sell it?

**Short answer:**

- Zillow, Realtor.com and Redfin let any signed-in user open an owner view of a home with no proof. To edit the
  home they ask for a name that anyone can read in public records, plus a declaration. None of them asks for a
  document at that point.
- On Realtor.com and Redfin a homeowner cannot publish a for-sale listing at all: the listing and its price come
  from a licensed agent through the MLS. Only Zillow lets an owner post a listing directly.
- GeoZentra has no user-published listing, no verified link between a user and a property, and no private
  document upload today. It does have county owner and deed records, a manual review flow for realtor licenses
  (SCRUM-199/200) and history tables that this proposal reuses.
- Proposed MVP: the user submits documents, an administrator compares them with the county record and decides,
  every step is logged, and the approval can be disputed and revoked. Publishing a listing or changing its price
  requires an approved, active authority for that property.

Scope: mortgage, loan and other financing features of the platforms were left out of this research and are not
part of the proposal.

## 1. Five notions to keep separate

| # | Notion | What it proves | What it does not prove | In GeoZentra today |
|---|---|---|---|---|
| 1 | **Account** | Someone controls an email address or a phone number | Anything about a property | Keycloak account; `users` table |
| 2 | **Claim** of a home page | The user says "this is my home" | Ownership. On the three platforms a claim needs one click | Nothing verified. `favorites`, `portfolio_holdings` (self-reported ownership share) and `crm_transactions` link users to properties without any check |
| 3 | **Legal owner** | The person is named on the recorded deed | That this GeoZentra account belongs to that person, or that co-owners agree | County data: `owners` + `property_owner` (owner of record), `sales` (grantor, grantee, deed book/page, instrument number) |
| 4 | **Licensed realtor** | The person holds a valid state license | That this owner hired this agent for this property | `realtor_license_verifications`, manual review, Keycloak role `realtor` (SCRUM-199/200/204) |
| 5 | **Listing authority** | This person may publish and price **this** property: the owner, an owner's representative, or an agent with a signed listing agreement | — | Does not exist. This is what the proposal adds |

Rules that follow:

- A verified email address or phone number is never proof of ownership (it is notion 1).
- A realtor license is never authority over a property (notion 4 is about the person, notion 5 about the
  property).
- Being the owner of record is not enough by itself: the account holder must be shown to be that person.

## 2. How three platforms handle it

Read on **2026-12-07**. Each cell names its source; the list of sources follows the table. Evidence labels:

| Label | Meaning |
|---|---|
| **Official** | Stated on the platform's own page, read in full |
| **Extract** | The platform's own page, read only through a search-result extract because the page blocks automated reading |
| **Observed** | Seen in the product by a team member with a normal account, up to the verification screen |
| **Not found** | No public page found that answers it |
| **Not readable** | A page probably answers it but could not be opened |

### 2.1 Matrix

| Question | Zillow | Realtor.com | Redfin |
|---|---|---|---|
| Who can claim a home | Any signed-in user: "Claim ownership" adds the home to "Your home" at once, with no question (**Observed** [Z10]). Described for homeowners (**Official** [Z1] [Z7]) | Any signed-in user: typing an address in My Home opens the Owner View with no question (**Observed** [R6]). Described for homeowners, free (**Official** [R1]) | Any signed-in user clicks "Claim home" (**Official** [F2]); the terms say the user is a homeowner or an agent acting for one (**Official** [F1] §2.3) |
| Proof asked to claim | None (**Observed** [Z10]) | None (**Observed** [R6]) | None (**Official** [F2]) |
| Proof asked to edit the home | Page "Verify Ownership": first name, last name and phone number, plus a checkbox "I am (or I have authority to act on behalf of) the owner of this home" (**Observed** [Z10]). What Zillow checks after "Continue" was not seen. The help article says only "answering a few questions" (**Extract** [Z8]) | Window "Owner verification": "What is the name on the title for this house?" with five names and "None of the above", plus the same kind of declaration (**Observed** [R6]) | Choose your name in a verification box, or use a verification email when the name is missing (**Official**, summary of [F3]; **Observed** [F11]). To correct price or sale history: "a deed, tax record, or assessment report" (**Official** [F5]) |
| Does a claim mean legal ownership | The terms never mention claiming or proof of ownership (**Official** [Z4], read in full). The help article says claiming "confirms you are the homeowner" and the verification page speaks of "your status as the legal owner" (**Observed** [Z9] [Z10]) | The terms never mention claiming or proof of ownership (**Official** [R5], read in full) | Not stated. "Redfin may require that you provide proof you are the owner of the subject property" (**Official** [F1] §2.5.3.1) |
| Does an email, phone or account count as proof | No: an account asks for "email address, phone number, or other contact information" (**Official** [Z4] §3). The email controls a by-owner listing: you manage it signed in with the email used to create it (**Extract** [Z11]) | Not stated. The user promises "true, accurate and complete information" (**Official** [R5]) | **Not found**. The verification email unlocks editing; nothing says it proves ownership ([F3]) |
| Who can publish a for-sale listing | The owner ("For Sale By Owner") or an agent. A by-owner listing goes through a verification step before it appears, and the checklist includes "verifying your phone number and location" (**Extract** [Z11]). Details of that verification: **Not readable** | Agents and brokers only, through the MLS: "Homeowners cannot manually add For Sale by Owner listings directly to Realtor.com at this time" (**Extract** [R2]) | Agents only, through the MLS: "Redfin does not allow a way to upload a FSBO listing directly" (**Official** [F6]). The terms allow posting only by the owner or the authorized exclusive listing agent (**Official** [F1] §2.5.3.1) |
| Who changes the asking price or status | By-owner listing: the owner, from the owner view (edit, extend, cancel; for sale, pending, sold). A listing posted through another site is edited there and updates within 24 to 48 hours (**Extract** [Z11]). Agent listing: the agent whose profile email matches the agent email of the listing feed, or the MLS agent ID; only their own listings (**Extract** [Z12]) | Listing content comes from the MLS feed (**Extract** [R2] [R3]). Who changes the price: **Not found** | Only the listing agent, through the MLS (**Official** [F7]). The owner edits home facts only when the home is not active, pending or contingent (**Official**, summary of [F3]) |
| What the owner's edits change | The public home facts; the Zestimate updates at once (**Official** [Z2]) | A "Personalized Estimate which is visible only to you" (**Observed** [R6]) | The public home facts, off market only ([F3]) |
| Wrong information and disputes | On a complaint Zillow "may investigate the allegation and determine in our sole discretion whether to remove" the content; disputes between users are left to the users (**Official** [Z4] §7B, §14) | Content "is not verified by Move", which may "refuse, modify, delete or move any Content" for any reason (**Official** [R5]). Correction steps: **Not found** | Corrections by support request with proof; "we do not remove property pages from Redfin"; the listing description is hidden on the owner's request; Redfin "may remove the listing at any time in its sole discretion" (**Official** [F5] [F8] [F1]) |
| Two people claim the same home | The second person sees "This home has already been claimed" with two paths: a recent purchase (claim again) or a claim in error ("provide information to prove you are the rightful owner"). A "verified claim" by someone else goes to the support team (**Observed** [Z9] [Z10]) | **Not found** | **Not found** (help center read; nothing on it) |
| How a claim ends | The user releases it: More, "Release Ownership Claim", with a reason, for example after selling (**Observed** [Z9]; **Extract** [Z8]). Automatic end after a sale: **Not found**. Access ends when the terms are broken (**Official** [Z4] §12) | **Not found**. Access can end "with or without notice" (**Official** [R5]) | The user unclaims the home (**Official** [F9]). After a sale: **Not found**. Access ends when the terms are broken (**Official** [F1] §2.3.3) |
| Agent and brokerage authority | A professional must have "all required authorizations and consents from your client" (**Official** [Z4] §4A). A listing publicly marketed by an agent must be in the MLS within one day or it is not shown (**Official** [Z5] [Z6]). License check when an agent claims a listing: **Not found** | The managing broker confirms the agent's license number with Broker Support (**Extract** [R4]) | The agent must have the owner's consent and the broker's authorization (**Official** [F1] §2.5.3.2) |
| Are owner names shown to the public | No: "Zillow does not provide property ownership names due to privacy policies" (**Extract** [Z8]) | The verification question lists a real title-holder name among the choices (**Observed** [R6]). Public home page: **Not found** | No more owner details than what is on the site; for the owner's name Redfin points to the county assessor (**Extract** [F10]) |

### 2.2 What the comparison shows

1. **A claim is self-declared.** On all three, opening the owner view of any home takes an account and one
   action.
2. **The verification is a name from public records.** Zillow asks for a name and a phone number, Realtor.com and
   Redfin ask the user to pick the owner's name. County records are public, so this proves little. On
   Realtor.com the question was opened twice for the same home: four of the five names changed and one stayed,
   so the title holder's name can be found by elimination, and the question itself shows it to anyone.
3. **Documents appear only for important corrections** (Redfin: deed, tax record or assessment report).
4. **The price of a home for sale belongs to the licensed agent and the MLS** on Realtor.com and Redfin. Their
   light owner check is acceptable because an owner cannot publish or price a listing there. Zillow, which lets
   owners list, adds a review before the listing appears.
5. **Disputes are handled after the fact** and at the platform's discretion. Only Zillow shows a path for a
   second claimant; none publishes what happens to a claim when the home is sold.
6. **Two of the three do not show owner names** to the public.

### 2.3 Limits of this research

| Limit | Detail |
|---|---|
| Blocked pages | zillow.com, the Zillow help center, realtor.com and the Realtor.com support site refuse automated reading, and their terms forbid it. Their terms of use were copied by hand from the official pages; some help articles were read only as search extracts (label **Extract**) |
| Summary instead of quote | Redfin's "Edit Your Home Facts" [F3] was returned as a summary, not word for word |
| Verification not completed | On Zillow and Realtor.com the verification form was not submitted, so what happens after it is unknown |
| Not found | Realtor.com: correction steps, who changes a price, two claimants, removing a claim. Redfin: two claimants, whether the email link is treated as proof. All three: an automatic end of a claim after a sale |
| Dates | Help pages change. Everything here is as read on 2026-12-07 |

### 2.4 Sources

Zillow

- [Z1] Press release, 2024-12-10: https://zillow.mediaroom.com/2024-12-10-Santas-House-returns-to-Zillow-with-new-Let-Santa-Know-You-Moved-feature
- [Z2] Press release, 2015-02-27: https://zillow.mediaroom.com/2015-02-27-Homeowners-Can-Now-Change-Their-Home-Facts-Watch-Zestimate-Update-Immediately
- [Z3] Press release, 2006-09-20 ("online private verification process"): https://zillow.mediaroom.com/2006-09-20-Zillow-com-Opens-Up-Database-to-Let-Homeowners-Contribute
- [Z4] Terms of Use, updated 2025-10-28: https://www.zillow.com/z/corp/terms/
- [Z5] Press release, 2025-04-24: https://zillow.mediaroom.com/2025-04-24-West-USA-Realty-joins-Zillow-in-championing-transparent-listing-practices
- [Z6] Press release, 2025-04-10: https://zillow.mediaroom.com/2025-04-10-Zillow-and-eXp-announce-consumer-first-commitment-to-real-estate-transparency
- [Z7] Help center search "claim my home": https://www.zillow.help/global-search/claim%20my%20home
- [Z8] Help article "How do I claim or unclaim ownership of my home?": https://www.zillow.help/article/How-do-I-claim-or-unclaim-ownership-of-my-home ; help article "Can I find out who owns a property on Zillow?", listed at https://www.zillow.help/global-search/verify%20ownership
- [Z9] Help article "Claim your home on Zillow", reached from [Z7] (read on screen)
- [Z10] Product screens: "Claim ownership" on a home page, "Your home", "Verify Ownership", "This home has already been claimed" (zillow.com, signed in)
- [Z11] Help center search "edit my For Sale By Owner listing" (articles on editing, status, checklist and "Where is my FSBO listing?"): https://www.zillow.help/global-search/edit%20my%20For%20Sale%20By%20Owner%20listing
- [Z12] "About Linking and Claiming Listings": https://www.zillow.com/c/about-linking-and-claiming-listings/ ; "Can I claim any listing on Zillow?": https://www.zillow.help/article/can-i-claim-any-listing-on-zillow-zd203316594

Realtor.com

- [R1] Press release, 2026-06-09 (PR Newswire): https://www.prnewswire.com/news-releases/realtorcom-gives-americas-87-million-homeowners-a-smarter-way-to-manage-their-most-valuable-asset-302794559.html
- [R2] Help article on for-sale-by-owner listings: https://moveinc.my.site.com/Support/s/article/does-realtor-com-display-for-sale-by-owner-listings
- [R3] Help article on listing photos: https://moveinc.my.site.com/Support/s/article/Adding-Photos-to-Listings
- [R4] Help article on changing brokerages: https://moveinc.my.site.com/Support/s/article/updating-readyconnect-concierge-account-information-after-changing-brokerages
- [R5] Terms of Use: https://www.realtor.com/terms-of-service/
- [R6] Product screens: My Home, Owner View and "Owner verification": https://www.realtor.com/myhome (signed in)

Redfin

- [F1] Terms of Use: https://www.redfin.com/about/terms-of-use
- [F2] Home Report: https://support.redfin.com/hc/en-us/articles/360001432672-Home-Report
- [F3] Edit Your Home Facts: https://support.redfin.com/hc/en-us/articles/360001433172-Edit-Your-Home-Facts
- [F4] Owner Estimate: https://support.redfin.com/hc/en-us/articles/360018505351-Owner-Estimate
- [F5] How do I remove my home from Redfin: https://support.redfin.com/hc/en-us/articles/38493151019419-How-do-I-remove-my-home-from-Redfin
- [F6] For Sale By Owner: https://support.redfin.com/hc/en-us/articles/360009396352-For-Sale-By-Owner-FSBO
- [F7] Selling FAQ: https://support.redfin.com/hc/en-us/articles/360001433212-Selling-FAQ
- [F8] About This Home: https://support.redfin.com/hc/en-us/articles/360023969231-About-This-Home
- [F9] Unclaim a Home: https://support.redfin.com/hc/en-us/articles/360007864951-Unclaim-a-Home
- [F10] Owner Information on Redfin: https://support.redfin.com/hc/en-us/articles/360020672791-Owner-Information-on-Redfin
- [F11] Product screen: owner name verification before editing home facts (redfin.com, signed in)

## 3. What GeoZentra has today

| Topic | State | Where |
|---|---|---|
| A listing a user can publish or price | None. Listings are imported provider data only | SCRUM-118 `listing_sources` (V45, admin only, source `REALTOR_COM` still `PENDING`); SCRUM-119 import merged (#341, `listings` table V66); SCRUM-120 matching to properties in review (PR #353) |
| Verified link between a user and a property | None | `favorites`, `portfolio_holdings`, `crm_transactions`, `property_contact_requests` are unverified |
| Owner of record | Available per county | `owners` and `property_owner`; `sales` with grantor and grantee names, deed book and page, instrument number, sale date |
| Verification with manual review | Exists for realtor licenses | `realtor_license_verifications` (V37): one row per submission, never edited, `PENDING_REVIEW` / `VERIFIED` / `REJECTED`, reviewer, reason, one pending request per user, row lock on decision; expiry scheduler removes the role |
| Admin review queues | Three | Realtor licenses, role requests (`role_requests`), data-quality reviews |
| Decision history | Per feature, append-only | `role_grant_events` (V50), `data_quality_issue_reviews` (V41). No general audit table |
| Private document upload by users | None | Only admin CSV imports and property images on S3; presigned links exist for images only |
| Roles | `admin`, `investor`, `realtor`, `lender` | No owner or seller role |
| Report or dispute by users | None | — |
| Route security | Every route must be listed; unknown routes are denied | `SecurityConfig` ends with `anyRequest().denyAll()`; writes on `/api/properties/**` are denied except favorite and compare |

## 4. Proposed MVP: manual review of listing authority

### 4.1 Principles

1. An account or a claim gives nothing. Only an **approved, active listing authority for the property** allows
   publishing the listing, changing its asking price or changing its status.
2. Authority is given **per property and per user**, never as a role on the account.
3. A person decides. County data helps the reviewer; in the MVP it never approves or rejects by itself.
4. Every request, decision and revocation is kept. Nothing is overwritten.
5. Documents are private: only the applicant and the reviewers can open them.

### 4.2 Who can ask, and with what

| Authority type | Who | Evidence submitted |
|---|---|---|
| `OWNER` | A person named on the recorded deed | Government photo ID, and one of: recorded deed, current property tax bill, or assessment notice in the applicant's name |
| `OWNER_REPRESENTATIVE` | Someone acting for the owner: power of attorney, executor, trustee, officer of an owning company | Own photo ID, and the document that gives the power: power of attorney, letters of administration, trust certificate, or company resolution |
| `LISTING_AGENT` | A realtor hired by the owner | A `VERIFIED` license (SCRUM-199/200), and the listing agreement signed by the owner with its start and end dates |

With every request: the property, the type, a declaration that the information is true and that the applicant
owns the home or is authorized, and for a representative or an agent the owner's name as written on the deed.
Loan statements and other financing documents are not requested and should be refused.

### 4.3 Statuses

| Status | Meaning | Next |
|---|---|---|
| `SUBMITTED` | Sent by the applicant, waiting in the queue | `UNDER_REVIEW`, `WITHDRAWN` |
| `UNDER_REVIEW` | A reviewer has opened it | `APPROVED`, `REJECTED`, back to `SUBMITTED` when more information is asked |
| `APPROVED` | Authority is active from the decision date, until its end date if it has one | `REVOKED`, `EXPIRED` |
| `REJECTED` | Refused with a reason. The applicant may submit a new request | — |
| `REVOKED` | An approval withdrawn, with a reason | — |
| `WITHDRAWN` | Cancelled by the applicant before a decision | — |
| `EXPIRED` | The end date passed (listing agreement, power of attorney) | — |

`WITHDRAWN` and `EXPIRED` are additions to the five statuses named in the ticket; they can be dropped from the MVP
by treating a withdrawal as a rejection and an expiry as a revocation with the reason "expired".

As for realtor licenses, a decided request is never edited: a new attempt is a new row.

### 4.4 What the reviewer does

| Check | Source |
|---|---|
| The name on the photo ID matches the applicant's account name | Submitted ID |
| That name is an owner of record of the property | `owners` through `property_owner`, and the grantee of the newest `sales` row |
| The deed reference on the submitted document matches the record | `sales.official_record_book`, `official_record_page`, `instrument_number` |
| The county record is recent enough | Date of the last import for the county; when in doubt, the county recorder's public search |
| Representative: the power document names the owner of record and the applicant, and is in force | Submitted document |
| Agent: the license is `VERIFIED` and not expired; the agreement is signed by the owner of record and covers today | `realtor_license_verifications`; submitted agreement |
| No other active authority or pending request conflicts | The requests of the same property |

Actions: start review, ask for more information (with a message), approve (with the evidence checked and an end
date when the type has one), reject (with a reason), revoke (with a reason). A reviewer cannot decide their own
request.

### 4.5 Disputes and conflicts

| Case | Rule proposed |
|---|---|
| A second user asks for authority over a property that already has an active one | The new request is flagged `CONFLICT` and goes to the queue. The existing authority stays active until a reviewer decides. Two owners of the same deed can both be approved |
| Someone reports "I am the owner and I did not allow this" | A dispute is opened on the authority. The reviewer may suspend publishing and price changes while it is examined, then keeps or revokes the authority. The reporter is asked for the same evidence as an applicant |
| An owner and an agent both hold authority | Allowed. Which of them may change the price is a product decision (open question 4) |

### 4.6 Revocation

| Trigger | How it is detected | Effect |
|---|---|---|
| The property is sold | A county import brings a `sales` row newer than the approval, with a different grantee | The authority is flagged for review; the reviewer revokes it. Automatic revocation can come later |
| The listing agreement or the power of attorney ends | End date on the approval | `EXPIRED` by a scheduled job, as for license expiry |
| The realtor license expires or is rejected | Existing license expiry scheduler | The agent's authorities are revoked |
| A dispute is upheld, or evidence proves false | Reviewer decision | `REVOKED` with the reason |
| The holder gives it up | Holder action | `REVOKED` with the reason "released by holder" |

When an authority ends, the listings it supports are unpublished or frozen (open question 5), and the holder is
notified.

### 4.7 Audit trail

One append-only table of events, in the style of `role_grant_events`: request submitted, review started,
information asked, approved, rejected, revoked, expired, withdrawn, dispute opened, dispute closed, document
uploaded, document opened by a reviewer. Each event keeps the request, the actor, the time, the status before and
after, and the reason. The applicant sees the events of their own requests without reviewer names; administrators
see everything.

## 5. Backend outline

A design sketch for the follow-up tickets, not a specification.

### 5.1 Tables

| Table | Main columns |
|---|---|
| `listing_authority_requests` | `id`, `user_id`, `property_id`, `authority_type`, `status`, `owner_name_declared`, `declaration_accepted_at`, `submitted_at`, `reviewed_by_user_id`, `decided_at`, `decision_reason`, `valid_from`, `valid_until`, `conflict` (boolean), `revoked_by_user_id`, `revoked_at`, `revocation_reason`, audit timestamps. Partial unique index: one open request (`SUBMITTED` or `UNDER_REVIEW`) per user and property |
| `listing_authority_documents` | `id`, `request_id`, `document_type` (`PHOTO_ID`, `DEED`, `TAX_BILL`, `ASSESSMENT_NOTICE`, `POWER_OF_ATTORNEY`, `LETTERS_OF_ADMINISTRATION`, `TRUST_CERTIFICATE`, `COMPANY_RESOLUTION`, `LISTING_AGREEMENT`), `storage_key`, `original_filename`, `content_type`, `size_bytes`, `sha256`, `uploaded_at`, `deleted_at` |
| `listing_authority_events` | `id`, `request_id`, `event_type`, `from_status`, `to_status`, `actor_user_id`, `reason`, `created_at`. Insert only |
| `listing_authority_disputes` | `id`, `request_id`, `reported_by_user_id`, `statement`, `status` (`OPEN`, `UPHELD`, `DISMISSED`), `decided_by_user_id`, `decided_at`, `decision_reason` |

Identity numbers (ID card or license numbers) are not copied into columns; they stay inside the stored document.

### 5.2 Endpoints

| Endpoint | Caller | Purpose |
|---|---|---|
| `POST /api/users/me/listing-authority-requests` | Signed-in user | Create a request for a property |
| `GET /api/users/me/listing-authority-requests`, `GET .../{id}` | Signed-in user | Own requests, with status and reasons |
| `POST .../{id}/documents` (multipart), `DELETE .../{id}/documents/{docId}` | Request owner, while the request is open | Add or remove a document |
| `POST .../{id}/withdraw`, `POST .../{id}/release` | Request owner | Cancel before a decision; give up an approved authority |
| `GET /api/properties/{id}/listing-authority/me` | Signed-in user | Whether the caller holds an active authority for the property |
| `POST /api/properties/{id}/listing-authority-disputes` | Signed-in user | Report an authority |
| `GET /api/admin/listing-authority-requests?status=&conflict=` , `GET .../{id}` | `admin` | Review queue and detail, with the county owner and deed data side by side |
| `GET /api/admin/listing-authority-requests/{id}/documents/{docId}/link` | `admin` | Short-lived link to a document; writes an event |
| `POST /api/admin/listing-authority-requests/{id}/start-review`, `/request-info`, `/approve`, `/reject`, `/revoke` | `admin` | Reviewer actions |
| `GET /api/admin/listing-authority-disputes`, `POST .../{id}/uphold`, `/dismiss` | `admin` | Disputes |

### 5.3 Permission rules

- User routes need a valid token; a request that is not the caller's answers `404` (the `findByIdAndUser_Id`
  pattern used across the service).
- Admin routes sit under `/api/admin/**`, already limited to the role `admin`. A reviewer cannot decide their own
  request (`403`).
- Every new route is added to `SecurityConfig` explicitly, because unknown routes are denied.
- The check that matters: any future endpoint that publishes a listing, changes its asking price or its status
  calls one service method, "does this user hold an active authority for this property", and refuses with `403`
  otherwise. A `LISTING_AGENT` authority also requires the `realtor` role at that moment.
- Decisions lock the request row (`SELECT ... FOR UPDATE`), as in the license review, so two reviewers cannot
  decide the same request.

### 5.4 Private documents and retention

| Topic | Proposal |
|---|---|
| Storage | A separate private S3 bucket (or a dedicated prefix with its own policy), all public access blocked, server-side encryption. The existing images bucket returns public-style links and must not be used |
| Access | No permanent link. The service issues a presigned link valid a few minutes, only to the applicant and to administrators, and records each reviewer access as an event |
| Upload | Through the service (multipart), PDF, JPEG or PNG, size limit (for example 10 MB per file), type checked from the content, SHA-256 stored. Malware scanning is an open question |
| In the database | Only metadata and the storage key. No document content, no ID numbers |
| Retention | To be set with legal advice (open question 7). Starting point: delete the files of rejected or withdrawn requests after 90 days; keep the files of approved requests while the authority is active and for a fixed period after it ends; always keep the metadata, hash and events |
| Logs | File names and document content are never written to application logs |

## 6. Follow-up tickets proposed

These do not repeat SCRUM-50 and SCRUM-118/119/120, which cover listing data imported from a provider and its
matching to our properties. They cover the authority of a user over a property. SCRUM-80 was named in the ticket
but nothing under that key was found in the repository or its history, so overlap with it could not be checked
(open question 10).

| # | Ticket | Depends on |
|---|---|---|
| 1 | Data model and migration for listing authority requests, documents, events and disputes | — |
| 2 | Private document storage: bucket, encryption, upload, short-lived links, access events | 1 |
| 3 | Applicant endpoints: create, list, add documents, withdraw, release | 1, 2 |
| 4 | Admin review queue and actions, with the county owner and deed data shown next to the request | 1, 2 |
| 5 | Authority check service, and its use by the endpoints that publish or price a listing | 1, and the product decision on user-published listings |
| 6 | Disputes: report by a user, admin decision, suspension while open | 1, 4 |
| 7 | Revocation triggers: end dates, license expiry, newer county sale | 1, 4 |
| 8 | Notifications to applicants and holders (submitted, decided, revoked, disputed) through notification-service | 3, 4 |
| 9 | Document retention job and its configuration | 2, legal decision |
| 10 | Front end: request form, status page, admin queue | 3, 4 |

## 7. Open questions for the product team

1. **Who may list in the MVP?** Owners only, owners and agents, or agents only as on Realtor.com and Redfin? A
   listing published by an owner without an agent is a product and legal choice per state.
2. **Co-owners.** When the deed names several owners, is one owner's request enough, or must all agree?
3. **Homes owned by a company or a trust.** Which documents prove that the applicant may act for it?
4. **Owner and agent together.** When both hold authority, who may change the asking price?
5. **End of authority.** Is the listing unpublished at once, or frozen until someone else is approved?
6. **States.** The license flow accepts Florida only. Does listing authority start with Florida, or Florida and
   Arizona?
7. **Retention and legal wording.** How long are identity documents kept, and who approves the declaration text?
8. **Owner names shown to guests.** The property detail returns county owner names to every visitor, including
   guests. Zillow does not show owner names "due to privacy policies" and Redfin points to the county instead.
   Should GeoZentra keep showing them, and should the review screen be the only place that needs them?
9. **Realtor.com as a listing source.** The Realtor.com terms read for this research forbid scraping and access
   by "any automated means", including an "API client", and the use of its content for AI. The source
   `REALTOR_COM` of SCRUM-118 (Realtor.com data through HomeHarvest) is still `PENDING`; this should be weighed
   before it is authorized.
10. **SCRUM-80.** What does it cover, so that the follow-up tickets do not duplicate it?
11. **Identity checks.** Is manual comparison of a photo ID enough for the MVP, or is an identity-verification
    provider wanted later?
12. **Disputes from people without an account.** Can an owner who is not a user report a listing, and through
    which channel?
13. **Imported and user listings for the same home.** When an imported agent listing and a user's listing
    describe the same property, which one is shown, and does the imported one count as evidence of an agent's
    authority?
