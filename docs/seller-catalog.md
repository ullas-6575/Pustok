# Seller approval and catalog

BUYER: open /buyer/seller-application (Apply as a merchant in the Account menu), submit shop name, phone and address. Pending applications cannot be duplicated; rejected applicants can apply again.

ADMIN: /admin/applications approves or rejects pending applications. Approval adds the MERCHANT role (the account keeps BUYER) and ends the applicant's existing logins: they sign in again to use the seller pages. Direct role assignment cannot grant MERCHANT.

ADMIN: /admin/categories creates, renames and deletes categories. Categories containing books cannot be deleted.

Approved MERCHANT: /seller/books creates, reads, updates and deletes their own books with title, author, BDT price, stock and category. Other merchants cannot modify these books. A merchant role without an approved profile cannot manage books. One account can add at most 30 new books and used-book listings together in 15 minutes; editing is not limited. Deleting a book asks for confirmation.

Homepage displays the newest stored books and an empty state. Migrations insert no books; only the local `demo` profile does ([demo-data.md](demo-data.md)). V3 Flyway migration creates seller_profile, category and book tables.

Verification: see [testing.md](testing.md).

Approved merchants retain access to buyer routes and the My account navigation. Merchant applications remain BUYER-only. /seller/orders/** is also open only to MERCHANT accounts, which manage their sales there ([seller-orders.md](seller-orders.md)); the rest of /seller/** is MERCHANT-only.
