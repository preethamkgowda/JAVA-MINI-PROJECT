This Java program is a Smart Campus Emergency Assistant built for East West Institute of Technology. It lets students and staff report emergencies, and lets administrators manage them, through both a console menu and a built-in website running on port 8080.

Reporting and prioritisation. A user reports an emergency by choosing a type (medical, fire, accident, security threat, missing person, electrical or other) and a campus location, with optional floor and room. The program asks yes/no questions about serious injury, spreading fire, immediate danger, multiple people and crowding. These produce a priority score and a priority level (CRITICAL, HIGH, MEDIUM or LOW). A response team is assigned automatically, and duplicate reports at the same place are flagged. A Quick SOS option files a CRITICAL report in one step.

Administration. Admin accounts have roles: Super Admin, Security, Medical and Maintenance. Each role can manage only certain emergency types, and only Super and Security admins can reassign teams. Passwords are salted and hashed with SHA-256. Admins can update statuses (Reported, Acknowledged, Responding, Resolved), add investigation notes, view feedback, manage contacts, and remove resolved emergencies. Removed records are copied to a separate file first.

Automation. A background timer checks every five seconds. It raises an escalation alert after two minutes without acknowledgement and a review alert at ten minutes. In demo mode it also advances statuses automatically over ten minutes.

Data and reports. Records are saved in emergency_data.txt and a readable emergengy.txt. The program also offers backups, CSV export, a notification log, statistics, a campus safety analysis, a monthly report, emergency drills, an evacuation assistant, QR location tokens and photo attachments. A hand-written PDF generator needs no library.

Website. The built-in HTTP server provides report and tracking pages, admin login and dashboard, and PDF downloads. It shares the same data as the console.

Design. The code demonstrates object-oriented ideas: encapsulation, inheritance, abstraction, interfaces and factories.
