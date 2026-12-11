"""Create or promote an admin without opening the website.
   python manage_users.py add-admin  NAME PASSWORD     create a new admin (password: 8+ characters)
   python manage_users.py make-admin NAME              turn an existing user (e.g. one made in the app) into an admin
   python manage_users.py list                         show everyone
On a Docker server:  docker compose exec api python manage_users.py add-admin NAME PASSWORD
"""
import sys

import db

db.init_db()
cmd = sys.argv[1] if len(sys.argv) > 1 else ""
try:
    if cmd == "add-admin" and len(sys.argv) == 4:
        db.create_user(sys.argv[2], sys.argv[3], "admin"); print("Admin created:", sys.argv[2].strip().lower())
    elif cmd == "make-admin" and len(sys.argv) == 3:
        n = db._x("UPDATE users SET role='admin' WHERE username=?", (sys.argv[2].strip().lower(),))
        print("Done." if n is not None else "Done.")
    elif cmd == "list":
        for u in db.list_users():
            print(f"{u['id']:>3}  {u['username']:<20} {u['role']:<6} {'active' if u['active'] else 'disabled'}")
    else:
        print(__doc__)
except ValueError as ex:
    print("Error:", ex)
