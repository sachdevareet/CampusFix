# CampusFix

Lightweight campus complaint and ticket management system built with Java (`HttpServer` + JDBC), MySQL, and vanilla HTML/CSS/JS.

## Features
- Role-Based Access Control (Student, Admin, Staff)
- Department-level ticket isolation
- Salted SHA-256 password hashing (with auto-migration)
- Staff-to-student resolution remarks

## Tech Stack
- **Backend:** Java (`HttpServer`, JDBC)
- **Database:** MySQL
- **Frontend:** HTML, CSS, JavaScript

## Running Locally
1. Configure MySQL database settings in `src/com/campusfix/config/DBConnection.java`.
2. Compile and run using `run.bat`.
