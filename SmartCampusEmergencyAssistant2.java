import java.util.Scanner;
import java.io.File;
import java.io.FileWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.nio.file.Path;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI; // CHANGED
import java.awt.Desktop; // CHANGED
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

public class SmartCampusEmergencyAssistant2 {

    static Scanner sc = new Scanner(System.in);

    // Maximum 10000 emergency records
    static final int MAX_REPORTS = 10000;

    // Escalation and ten-minute review timers. A timer never declares a real
    // emergency resolved unless AUTO_PROGRESS_ENABLED is true (demo simulation below).
    static final long ESCALATION_DELAY_MILLIS = 2L * 60L * 1000L;
    static final long TEN_MINUTE_REVIEW_MILLIS = 10L * 60L * 1000L;

    // Automatic status progression (simulation for the college demo):
    // REPORTED -> ACKNOWLEDGED (2.5 min) -> RESPONDING (5 min) -> RESOLVED (10 min).
    // Set AUTO_PROGRESS_ENABLED to false to switch it off.
    // For a quick demo you can shorten the step:  java -Dauto.step.ms=5000 SmartCampusEmergencyAssistant2 // CHANGED (comment only)
    static final boolean AUTO_PROGRESS_ENABLED = true;
    static final long AUTO_STEP_MILLIS = Long.getLong("auto.step.ms", 150000L);   // 2.5 minutes
    static final long AUTO_RESOLVE_MILLIS = 4L * AUTO_STEP_MILLIS;               // 10 minutes
    static final String AUTO_CLEARED_STATUS = "CLEARED - EVERYTHING SETTLED"; // legacy status compatibility
    static final String NOTIFICATION_FILE = "notifications.log";
    static final String BACKUP_FOLDER = "emergency_backups";
    static final String ATTACHMENT_FOLDER = "emergency_attachments";
    static ScheduledExecutorService expiryScheduler;
    static String loggedInAdminUsername = "";
    static String loggedInAdminRole = "";
    static String[] emergencyId = new String[MAX_REPORTS];
    static String[] reporterName = new String[MAX_REPORTS];
    static String[] emergencyType = new String[MAX_REPORTS];
    static String[] emergencyLocation = new String[MAX_REPORTS];
    static String[] emergencyTime = new String[MAX_REPORTS];
    static String[] emergencyPriority = new String[MAX_REPORTS];
    static String[] emergencyStatus = new String[MAX_REPORTS];
    static String[] assignedTeam = new String[MAX_REPORTS];
    static int[] priorityScore = new int[MAX_REPORTS];

    // Extended fields are saved in the same emergency_data.txt file.
    // Older 9-column records are still supported by loadData().
    static long[] reportEpochMillis = new long[MAX_REPORTS];
    static String[] studentId = new String[MAX_REPORTS];
    static String[] acknowledgedTime = new String[MAX_REPORTS];
    static String[] respondingTime = new String[MAX_REPORTS];
    static String[] resolvedTime = new String[MAX_REPORTS];
    static String[] attachmentPath = new String[MAX_REPORTS];
    static String[] investigationNotes = new String[MAX_REPORTS];
    static int[] feedbackRating = new int[MAX_REPORTS];
    static String[] feedbackText = new String[MAX_REPORTS];
    static boolean[] escalationNotified = new boolean[MAX_REPORTS];
    static boolean[] tenMinuteReviewNotified = new boolean[MAX_REPORTS];

    // Editable campus emergency contacts (demo defaults; replace with real numbers).
    static String[] contactNames = {
            "Campus Security", "Campus Medical Center", "Campus Maintenance",
            "Student Affairs", "General Campus Office", "Emergency Services"
    };
    static String[] contactNumbers = {
            "9000000001", "9000000002", "9000000003", "9000000004",
            "9000000005", "112"
    };

    static int emergencyCount = 0;
    static int nextId = 1001;

    // Emergency IDs come from a pool of MAX_REPORTS (1000) numbers: EMG1001 ... EMG2000.
    // After all 1000 IDs have been issued, IDs freed by removed emergencies are reassigned
    // to later reports.
    static final int ID_FIRST = 1001;
    static final String ID_COUNTER_FILE = "emergency_id_counter.txt";
    static final String REMOVED_FILE = "removed_emergencies.txt";

    // Local file used to save all emergency records
    static final String DATA_FILE = "emergency_data.txt";

    // Readable text file that stores all the emergency reports
    static final String REPORTS_TEXT_FILE = "emergengy.txt";

    // Local file used to save the admin account
    static final String ADMIN_FILE = "admin_account.txt";

    // Object-oriented layer. The original menu methods and data arrays remain
    // in place so the program flow and existing file format are preserved.
    static CampusUser currentUser;
    static final EmergencyRepository emergencyRepository = new EmergencyRepository();
    static final EmergencyNotifier notificationService =
            new CompositeEmergencyNotifier(
                    new FileEmergencyNotifier(),
                    new ConsoleEmergencyNotifier());

    // =========================================================
    // OOP CONCEPT 1: ENCAPSULATION + CONSTRUCTORS + OBJECTS
    // EmergencyReport stores emergency information in private fields.
    // Overloaded constructors allow different ways to create a report.
    // =========================================================

    static class EmergencyReport {
        private String id;
        private String reporterName;
        private String emergencyType;
        private String location;
        private String reportedAt;
        private String priority;
        private String assignedTeam;
        private String status;
        private int priorityScore;
        private String studentId;
        private String statusUpdatedAt;

        public EmergencyReport() {
            this("", "", "", "", "", "LOW", "", "REPORTED", 0, "");
        }

        public EmergencyReport(String id, String reporterName, String emergencyType,
                               String location, String reportedAt, String priority,
                               String assignedTeam, String status) {
            this(id, reporterName, emergencyType, location, reportedAt, priority,
                    assignedTeam, status, 0, "");
        }

        public EmergencyReport(String id, String reporterName, String emergencyType,
                               String location, String reportedAt, String priority,
                               String assignedTeam, String status, int priorityScore,
                               String studentId) {
            this.id = id;
            this.reporterName = reporterName;
            this.emergencyType = emergencyType;
            this.location = location;
            this.reportedAt = reportedAt;
            this.priority = priority;
            this.assignedTeam = assignedTeam;
            this.status = status;
            this.priorityScore = priorityScore;
            this.studentId = studentId;
        }

        public String getId() { return id; }
        public String getReporterName() { return reporterName; }
        public String getEmergencyType() { return emergencyType; }
        public String getLocation() { return location; }
        public String getReportedAt() { return reportedAt; }
        public String getPriority() { return priority; }
        public String getAssignedTeam() { return assignedTeam; }
        public String getStatus() { return status; }
        public int getPriorityScore() { return priorityScore; }
        public String getStudentId() { return studentId; }
        public String getStatusUpdatedAt() { return statusUpdatedAt; }

        public void setStatus(String status) { this.status = status; }
        public void setAssignedTeam(String assignedTeam) { this.assignedTeam = assignedTeam; }
        public void setPriorityScore(int priorityScore) { this.priorityScore = priorityScore; }

        // Overloaded setter: status can be updated with or without a timestamp.
        public void setStatus(String status, String resolutionTime) {
            this.status = status;
            this.statusUpdatedAt = resolutionTime == null ? "" : resolutionTime;
        }
    }

    // Factory pattern centralizes object creation.
    static class EmergencyReportFactory {
        static EmergencyReport create(String id, String name, String type,
                                      String location, String time, String priority,
                                      String team, String status, int score, String studentId) {
            return new EmergencyReport(id, name, type, location, time, priority,
                    team, status, score, studentId);
        }
    }

    // Repository encapsulates storage and searching of EmergencyReport objects.
    static class EmergencyRepository {
        private final List<EmergencyReport> reports = new ArrayList<>();

        public synchronized void add(EmergencyReport report) {
            if (report != null) reports.add(report);
        }

        public synchronized void replaceAll(List<EmergencyReport> newReports) {
            reports.clear();
            if (newReports != null) reports.addAll(newReports);
        }

        public synchronized EmergencyReport findById(String id) {
            if (id == null) return null;
            for (EmergencyReport report : reports) {
                if (report.getId().equalsIgnoreCase(id)) return report;
            }
            return null;
        }

        public synchronized List<EmergencyReport> getAll() {
            return new ArrayList<>(reports);
        }

        public synchronized int size() { return reports.size(); }
    }

    // =========================================================
    // OOP CONCEPT 2: ABSTRACTION + INHERITANCE + POLYMORPHISM
    // CampusUser is abstract. Role subclasses override permission methods.
    // =========================================================

    static abstract class CampusUser {
        private final String username;
        private final String role;

        protected CampusUser(String username, String role) {
            this.username = username == null ? "" : username;
            this.role = role == null ? "" : role;
        }

        public String getUsername() { return username; }
        public String getRole() { return role; }
        public abstract String getUserType();
        public abstract boolean canManageEmergency(String emergencyType);

        public boolean canCreateAdminAccounts() { return false; }
        public boolean canReassignTeams() { return false; }
    }

    static class StudentUser extends CampusUser {
        public StudentUser(String username) { super(username, "STUDENT"); }
        @Override public String getUserType() { return "Student / Staff User"; }
        @Override public boolean canManageEmergency(String emergencyType) { return false; }
    }

    static abstract class AdminUser extends CampusUser {
        protected AdminUser(String username, String role) { super(username, role); }
    }

    static class SuperAdmin extends AdminUser {
        public SuperAdmin(String username) { super(username, "SUPER_ADMIN"); }
        @Override public String getUserType() { return "Super Administrator"; }
        @Override public boolean canManageEmergency(String type) { return true; }
        @Override public boolean canCreateAdminAccounts() { return true; }
        @Override public boolean canReassignTeams() { return true; }
    }

    static class SecurityAdmin extends AdminUser {
        public SecurityAdmin(String username) { super(username, "SECURITY_ADMIN"); }
        @Override public String getUserType() { return "Security Administrator"; }
        @Override public boolean canManageEmergency(String type) { return true; }
        @Override public boolean canReassignTeams() { return true; }
    }

    static class MedicalAdmin extends AdminUser {
        public MedicalAdmin(String username) { super(username, "MEDICAL_ADMIN"); }
        @Override public String getUserType() { return "Medical Administrator"; }
        @Override public boolean canManageEmergency(String type) {
            return "Medical Emergency".equals(type) || "Accident".equals(type);
        }
    }

    static class MaintenanceAdmin extends AdminUser {
        public MaintenanceAdmin(String username) { super(username, "MAINTENANCE_ADMIN"); }
        @Override public String getUserType() { return "Maintenance Administrator"; }
        @Override public boolean canManageEmergency(String type) {
            return "Electrical Problem".equals(type);
        }
    }

    // Factory chooses the appropriate administrator subtype at runtime.
    static class AdminFactory {
        static AdminUser create(String username, String role) {
            if ("SECURITY_ADMIN".equals(role)) return new SecurityAdmin(username);
            if ("MEDICAL_ADMIN".equals(role)) return new MedicalAdmin(username);
            if ("MAINTENANCE_ADMIN".equals(role)) return new MaintenanceAdmin(username);
            return new SuperAdmin(username);
        }
    }

    // =========================================================
    // OOP CONCEPT 3: INTERFACE + IMPLEMENTATION POLYMORPHISM
    // Notifications can be delivered through different implementations.
    // =========================================================

    interface EmergencyNotifier {
        void notify(String category, String id, String message);
    }

    static class FileEmergencyNotifier implements EmergencyNotifier {
        @Override
        public void notify(String category, String id, String message) {
            String line = getCurrentTime() + " | " + cleanText(category)
                    + " | " + cleanText(id) + " | " + cleanText(message);
            try (FileWriter writer = new FileWriter(NOTIFICATION_FILE, true)) {
                writer.write(line + System.lineSeparator());
            } catch (Exception e) {
                System.out.println("Could not write notification log.");
            }
        }
    }

    static class ConsoleEmergencyNotifier implements EmergencyNotifier {
        @Override
        public void notify(String category, String id, String message) {
            System.out.println("Notification logged locally: " + category);
        }
    }

    static class CompositeEmergencyNotifier implements EmergencyNotifier {
        private final List<EmergencyNotifier> channels = new ArrayList<>();

        CompositeEmergencyNotifier(EmergencyNotifier... notifiers) {
            if (notifiers != null) {
                for (EmergencyNotifier notifier : notifiers) {
                    if (notifier != null) channels.add(notifier);
                }
            }
        }

        @Override
        public void notify(String category, String id, String message) {
            for (EmergencyNotifier channel : channels) {
                channel.notify(category, id, message);
            }
        }
    }

    // =========================================================
    // OOP CONCEPT 4: INHERITANCE + METHOD OVERRIDING FOR RESPONSE TEAMS
    // =========================================================

    static abstract class ResponseTeam {
        private final String teamName;
        protected ResponseTeam(String teamName) { this.teamName = teamName; }
        public String getTeamName() { return teamName; }
        public abstract boolean handles(String emergencyType);
    }

    static class MedicalResponseTeam extends ResponseTeam {
        MedicalResponseTeam() { super("Campus Medical Team"); }
        @Override public boolean handles(String type) {
            return "Medical Emergency".equals(type) || "Accident".equals(type);
        }
    }

    static class FireResponseTeam extends ResponseTeam {
        FireResponseTeam() { super("Security / Fire Response Team"); }
        @Override public boolean handles(String type) { return "Fire".equals(type); }
    }

    static class SecurityResponseTeam extends ResponseTeam {
        SecurityResponseTeam() { super("Campus Security Team"); }
        @Override public boolean handles(String type) { return "Security Threat".equals(type); }
    }

    static class StudentAffairsResponseTeam extends ResponseTeam {
        StudentAffairsResponseTeam() { super("Security / Student Affairs Team"); }
        @Override public boolean handles(String type) { return "Missing Person".equals(type); }
    }

    static class MaintenanceResponseTeam extends ResponseTeam {
        MaintenanceResponseTeam() { super("Electrical Maintenance Team"); }
        @Override public boolean handles(String type) { return "Electrical Problem".equals(type); }
    }

    static class GeneralResponseTeam extends ResponseTeam {
        GeneralResponseTeam() { super("Campus Administration Team"); }
        @Override public boolean handles(String type) { return true; }
    }

    static ResponseTeam createResponseTeam(String type) {
        ResponseTeam[] teams = {
                new MedicalResponseTeam(), new FireResponseTeam(),
                new SecurityResponseTeam(), new StudentAffairsResponseTeam(),
                new MaintenanceResponseTeam(),
                new GeneralResponseTeam()
        };
        for (ResponseTeam team : teams) {
            if (team.handles(type)) return team;
        }
        return new GeneralResponseTeam();
    }

    // Rebuild the object repository from the original arrays. Keeping these
    // arrays preserves the existing program layout and backwards-compatible files.
    static synchronized void syncEmergencyObjects() {
        List<EmergencyReport> objects = new ArrayList<>();
        for (int i = 0; i < emergencyCount; i++) {
            objects.add(EmergencyReportFactory.create(
                    emergencyId[i], reporterName[i], emergencyType[i],
                    emergencyLocation[i], emergencyTime[i], emergencyPriority[i],
                    assignedTeam[i], emergencyStatus[i], priorityScore[i], studentId[i]));
        }
        emergencyRepository.replaceAll(objects);
    }

    // =========================================================
    // MAIN METHOD
    // =========================================================

    public static void main(String[] args) {

        // Display the institute welcome message when the program starts.
        System.out.println("\nWELCOME TO EAST WEST INSTITUTE OF TECHNOLOGY SMART CAMPUS EMERGENCY ASSISTANT SYSTEM");

        // Load previous data and check for missed escalation/review deadlines.
        loadData();
        writeReportsTextFile();
        loadContacts();
        updateExpiredEmergencies();
        startAutoClearMonitor();

        // CHANGED: the website now always starts automatically and opens in the browser.
        // If it fails (e.g. port 8080 in use) startWebsite() prints the error and the menu continues.
        startWebsite();

        int choice;

        do {

            System.out.println("\n===============================================");
            System.out.println("       SMART CAMPUS EMERGENCY ASSISTANT");
            System.out.println("===============================================");
            System.out.println("1. Student Menu");
            System.out.println("2. Emergency Administrator Login");
            System.out.println("3. Emergency Statistics");
            System.out.println("4. Campus Safety Analysis");
            System.out.println("5. Emergency Drill Mode");
            System.out.println("6. Create Admin Account");
            System.out.println("7. Quick SOS (One-Click Emergency)");
            System.out.println("8. Open Website in Browser"); // CHANGED
            System.out.println("9. Exit");
            System.out.println("===============================================");

            choice = readInt("Enter your choice: ");

            switch (choice) {

                case 1:
                    studentMenu();
                    break;

                case 2:
                    adminLogin();
                    break;

                case 3:
                    showStatistics();
                    break;

                case 4:
                    safetyAnalysis();
                    break;

                case 5:
                    emergencyDrill();
                    break;

                case 6:
                    // Allow the first administrator account to be created
                    // directly from the main menu.
                    if (loadAdminAccount() != null || new File(ADMIN_FILE).exists()) {
                        System.out.println("An admin account already exists. "
                                + "Choose option 2 to log in.");
                    } else {
                        createAdminAccount();
                    }
                    break;

                case 7:
                    quickSOS();
                    break;

                case 8:
                    // CHANGED: never fails / never says "already running".
                    if (webServer != null) {
                        System.out.println("Website is running. Opening http://localhost:" + WEB_PORT + " in your browser...");
                        openBrowser("http://localhost:" + WEB_PORT);
                    } else {
                        startWebsite(); // starts the server and opens the browser
                    }
                    break;

                case 9:

                    // Save one final time and create an automatic exit backup.
                    stopWebsite();
                    saveData();
                    createDataBackup();

                    System.out.println("\nData saved successfully.");
                    System.out.println("Thank you for using the system.");
                    break;

                default:
                    System.out.println("Invalid choice.");
            }

        } while (choice != 9);

        if (expiryScheduler != null) {
            expiryScheduler.shutdownNow();
        }

        sc.close();
    }


    // =========================================================
    // AUTOMATIC EMERGENCY CLEARING AFTER 10 MINUTES
    // =========================================================

    static void startAutoClearMonitor() {

        expiryScheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread thread = new Thread(r, "Emergency-Monitor");
            thread.setDaemon(true);
            return thread;
        });

        // Check every five seconds for escalation and overdue review alerts.
        expiryScheduler.scheduleWithFixedDelay(
                () -> monitorEmergencyDeadlines(),
                5, 5, TimeUnit.SECONDS);
    }


    static synchronized void monitorEmergencyDeadlines() {

        boolean changed = false;
        long now = System.currentTimeMillis();

        for (int i = 0; i < emergencyCount; i++) {

            if (isResolvedStatus(emergencyStatus[i])) {
                continue;
            }

            long reportedAt = reportEpochMillis[i];
            if (reportedAt <= 0) {
                reportedAt = parseReportTime(emergencyTime[i]);
                reportEpochMillis[i] = reportedAt;
            }
            if (reportedAt <= 0) {
                continue;
            }

            long elapsed = now - reportedAt;

            // Automatic progression: REPORTED -> ACKNOWLEDGED -> RESPONDING -> RESOLVED
            if (autoProgressStatus(i, reportedAt, elapsed)) {
                changed = true;
                if (isResolvedStatus(emergencyStatus[i])) {
                    continue;
                }
            }

            if (elapsed >= ESCALATION_DELAY_MILLIS
                    && !escalationNotified[i]
                    && "REPORTED".equalsIgnoreCase(emergencyStatus[i])) {

                escalationNotified[i] = true;
                logNotification("ESCALATION", emergencyId[i],
                        "No acknowledgement after 2 minutes. Alert the assigned team and administrator.");
                System.out.println("\n[ESCALATION ALERT] " + emergencyId[i]
                        + " has not been acknowledged for 2 minutes.");
                changed = true;
            }

            if (elapsed >= TEN_MINUTE_REVIEW_MILLIS
                    && !tenMinuteReviewNotified[i]) {

                tenMinuteReviewNotified[i] = true;
                logNotification("TEN-MINUTE REVIEW", emergencyId[i],
                        "Ten-minute review deadline reached. Administrator must verify the real situation.");
                System.out.println("\n[TEN-MINUTE REVIEW] " + emergencyId[i]
                        + " requires administrator verification.");
                changed = true;
            }
        }

        if (changed) {
            saveData();
        }
    }


    // Compatibility wrapper used by existing program methods.
    static void updateExpiredEmergencies() {
        monitorEmergencyDeadlines();
    }


    static long parseReportTime(String value) {
        try {
            SimpleDateFormat format = new SimpleDateFormat("dd-MM-yyyy HH:mm:ss");
            format.setLenient(false);
            Date parsed = format.parse(value);
            return parsed == null ? 0L : parsed.getTime();
        } catch (Exception e) {
            return 0L;
        }
    }


    static boolean isResolvedStatus(String status) {
        return "RESOLVED".equalsIgnoreCase(status)
                || AUTO_CLEARED_STATUS.equalsIgnoreCase(status);
    }


    static boolean canManageEmergency(int index) {
        String type = emergencyType[index] == null ? "" : emergencyType[index];

        if (currentUser instanceof AdminUser) {
            // The correct override is selected according to the admin object.
            return currentUser.canManageEmergency(type);
        }

        // Backwards-compatible fallback for any legacy call without an object.
        if ("SUPER_ADMIN".equals(loggedInAdminRole)
                || "SECURITY_ADMIN".equals(loggedInAdminRole)) return true;
        if ("MEDICAL_ADMIN".equals(loggedInAdminRole)) {
            return "Medical Emergency".equals(type) || "Accident".equals(type);
        }
        if ("MAINTENANCE_ADMIN".equals(loggedInAdminRole)) {
            return "Electrical Problem".equals(type);
        }
        return false;
    }


    static void logNotification(String category, String id, String message) {
        // Runtime polymorphism: the composite sends the message to each
        // EmergencyNotifier implementation registered above.
        notificationService.notify(category, id, message);
    }


    static String formatDuration(long millis) {
        if (millis < 0) millis = 0;
        long seconds = millis / 1000;
        long hours = seconds / 3600;
        long minutes = (seconds % 3600) / 60;
        long remainingSeconds = seconds % 60;
        return hours + "h " + minutes + "m " + remainingSeconds + "s";
    }


    // =========================================================
    // STUDENT MENU
    // =========================================================

    static void studentMenu() {

        CampusUser previousUser = currentUser;
        currentUser = new StudentUser("STUDENT");

        int choice;

        do {

            System.out.println("\n============== STUDENT MENU ==============");
            System.out.println("1. Report Emergency");
            System.out.println("2. Emergency Instructions");
            System.out.println("3. Generate SOS Message");
            System.out.println("4. View Emergency Contacts");
            System.out.println("5. Track My Emergency");
            System.out.println("6. View Emergency History");
            System.out.println("7. Search Emergency");
            System.out.println("8. Evacuation Assistant");
            System.out.println("9. One-Click SOS");
            System.out.println("10. Back to Main Menu");
            System.out.println("===========================================");

            choice = readInt("Enter your choice: ");

            switch (choice) {

                case 1:
                    reportEmergency();
                    break;

                case 2:
                    emergencyInstructions();
                    break;

                case 3:
                    generateSOS();
                    break;

                case 4:
                    emergencyContacts();
                    break;

                case 5:
                    trackEmergency();
                    break;

                case 6:
                    viewHistory();
                    break;

                case 7:
                    searchEmergency();
                    break;

                case 8:
                    evacuationAssistant();
                    break;

                case 9:
                    quickSOS();
                    break;

                case 10:
                    break;

                default:
                    System.out.println("Invalid choice.");
            }

        } while (choice != 10);

        currentUser = previousUser;
    }


    // =========================================================
    // 1. EMERGENCY REPORTING
    // =========================================================

    static void reportEmergency() {

        if (emergencyCount >= MAX_REPORTS) {

            System.out.println("Emergency storage is full.");
            return;
        }

        System.out.println("\n=========== REPORT EMERGENCY ===========");

        System.out.print("Enter your name: ");
        String name = sc.nextLine();

        while (name.trim().equals("")) {

            System.out.print(
                    "Name cannot be empty. Enter your name: ");

            name = sc.nextLine();
        }

        System.out.print("Enter student/staff ID (or press Enter to skip): ");
        String enteredStudentId = sc.nextLine().trim();

        // Select emergency type
        String type = chooseEmergencyType();

        // Select emergency location
        String location = chooseLocation();


        // =====================================================
        // SMART CLASSIFICATION QUESTIONS
        // =====================================================

        System.out.println("\n========= EMERGENCY QUESTIONS =========");

        int seriousInjury = 0;
        int fireSpreading = 0;
        int immediateDanger = 0;
        int multiplePeople = 0;
        int crowdedLocation = 0;


        // Medical and accident question
        if (type.equals("Medical Emergency")
                || type.equals("Accident")) {

            seriousInjury = readYesNo(
                    "Is someone seriously injured? (1-Yes / 2-No): ");
        }


        // Fire question
        if (type.equals("Fire")) {

            fireSpreading = readYesNo(
                    "Is the fire spreading? (1-Yes / 2-No): ");
        }


        // Common questions
        immediateDanger = readYesNo(
                "Is there immediate danger to people? (1-Yes / 2-No): ");


        multiplePeople = readYesNo(
                "Are multiple people involved? (1-Yes / 2-No): ");


        crowdedLocation = readYesNo(
                "Is this a crowded location? (1-Yes / 2-No): ");


        // Calculate score
        int score = calculatePriorityScore(
                type,
                seriousInjury,
                fireSpreading,
                immediateDanger,
                multiplePeople,
                crowdedLocation
        );


        // Determine priority
        String priority = classifyPriority(
                seriousInjury,
                fireSpreading,
                immediateDanger,
                score
        );


        // Generate Emergency ID (re-uses freed IDs once all 1000 have been issued)
        String id = allocateEmergencyId();
        if (id == null) {
            System.out.println("No free Emergency ID is available. Remove resolved emergencies first.");
            return;
        }


        // Current date and time
        String time = getCurrentTime();


        // Assign response team automatically
        String team = getTeam(type);


        // =====================================================
        // DUPLICATE CHECK
        // =====================================================

        int duplicateIndex =
                findDuplicate(type, location);


        if (duplicateIndex != -1) {

            System.out.println(
                    "\n===============================================");

            System.out.println(
                    "     POSSIBLE DUPLICATE EMERGENCY");

            System.out.println(
                    "===============================================");

            System.out.println(
                    "Existing Emergency : "
                    + emergencyId[duplicateIndex]);

            System.out.println(
                    "Location           : "
                    + emergencyLocation[duplicateIndex]);

            System.out.println(
                    "Status             : "
                    + emergencyStatus[duplicateIndex]);

            System.out.println(
                    "Similar emergency already exists.");

            System.out.println(
                    "Your report will still be recorded.");
        }


        // =====================================================
        // SAVE INFORMATION IN ARRAYS
        // =====================================================

        emergencyId[emergencyCount] = id;

        reporterName[emergencyCount] = name;

        emergencyType[emergencyCount] = type;

        emergencyLocation[emergencyCount] = location;

        emergencyTime[emergencyCount] = time;

        emergencyPriority[emergencyCount] = priority;

        emergencyStatus[emergencyCount] = "REPORTED";

        assignedTeam[emergencyCount] = team;

        priorityScore[emergencyCount] = score;
        reportEpochMillis[emergencyCount] = System.currentTimeMillis();
        studentId[emergencyCount] = enteredStudentId;
        acknowledgedTime[emergencyCount] = "";
        respondingTime[emergencyCount] = "";
        resolvedTime[emergencyCount] = "";
        attachmentPath[emergencyCount] = "";
        investigationNotes[emergencyCount] = "";
        feedbackRating[emergencyCount] = 0;
        feedbackText[emergencyCount] = "";
        escalationNotified[emergencyCount] = false;
        tenMinuteReviewNotified[emergencyCount] = false;


        emergencyCount++;


        // =====================================================
        // SAVE TO LOCAL FILE
        // =====================================================

        saveData();
        logNotification("NEW EMERGENCY", id,
                "New " + type + " report at " + location
                + ". Priority: " + priority + ". Assigned: " + team);

        System.out.print("Attach an incident photo? Enter image file path or press Enter to skip: ");
        String imageFile = sc.nextLine().trim();
        if (!imageFile.isEmpty()) {
            attachEmergencyImage(emergencyCount - 1, imageFile);
            saveData();
        }

        // =====================================================
        // DISPLAY RESULT
        // =====================================================

        System.out.println(
                "\n===============================================");

        System.out.println(
                "      EMERGENCY REPORTED SUCCESSFULLY");

        System.out.println(
                "===============================================");

        System.out.println(
                "Emergency ID       : " + id);

        System.out.println(
                "Reported By        : " + name);

        System.out.println(
                "Type               : " + type);

        System.out.println(
                "Location           : " + location);

        System.out.println(
                "Time               : " + time);

        System.out.println(
                "Priority Score     : " + score);

        System.out.println(
                "Priority           : " + priority);

        System.out.println(
                "Assigned Team      : " + team);

        System.out.println(
                "Status             : REPORTED");

        System.out.println(
                "Recommended Action : "
                + getRecommendedAction(priority));

        System.out.println(
                "===============================================");

        System.out.println(
                "Record saved to " + DATA_FILE);
        System.out.println(
                "Report also saved to " + REPORTS_TEXT_FILE);
        System.out.println("Escalation alert : after 2 minutes without acknowledgement");
        System.out.println(autoProgressDescription());
    }


    // =========================================================
    // EMERGENCY TYPE
    // =========================================================

    static String chooseEmergencyType() {

        while (true) {

            System.out.println("\n===== EMERGENCY TYPE =====");

            System.out.println(
                    "1. Medical Emergency");

            System.out.println(
                    "2. Fire");

            System.out.println(
                    "3. Accident");

            System.out.println(
                    "4. Security Threat");

            System.out.println(
                    "5. Missing Person");

            System.out.println(
                    "6. Electrical Problem");

            System.out.println(
                    "7. Other");


            int choice =
                    readInt("Select emergency type: ");


            switch (choice) {

                case 1:
                    return "Medical Emergency";

                case 2:
                    return "Fire";

                case 3:
                    return "Accident";

                case 4:
                    return "Security Threat";

                case 5:
                    return "Missing Person";

                case 6:
                    return "Electrical Problem";

                case 7:
                    return "Other";

                default:

                    System.out.println(
                            "Please select 1 to 7.");
            }
        }
    }


    // =========================================================
    // 2. EMERGENCY LOCATION
    // =========================================================

    static String chooseLocation() {

        while (true) {

            System.out.println("\n========== LOCATION ==========");

            System.out.println("1. MAIN BLOCK");
            System.out.println("2. CMM BLOCK");
            System.out.println("3. POLYTECHNIC BLOCK");
            System.out.println("4. NURSING BLOCK");
            System.out.println("5. PHARMACY BLOCK");
            System.out.println("6. MANAGMENT BLOCK");
            System.out.println("7. PARKING AREA");
            System.out.println("8. SKILL LAB");
            System.out.println("9. PLAYGROUND");
            System.out.println("10. CANTEEN");
            System.out.println("11. LIBRARY");
            System.out.println("12. BOY'S HOSTEL 1");
            System.out.println("13. BOY'S HOSTEL 2");
            System.out.println("14. LABORATORY");
            System.out.println("15. OTHER");
            System.out.println("16. Enter location QR code (from QR scanner)");
            System.out.println("17. View campus QR location codes");

            int choice =
                    readInt("Select location: ");

            switch (choice) {

                case 1:
                    return getDetailedLocation("MAIN BLOCK");

                case 2:
                    return getDetailedLocation("CMM BLOCK");

                case 3:
                    return getDetailedLocation("POLYTECHNIC BLOCK");

                case 4:
                    return getDetailedLocation("NURSING BLOCK");

                case 5:
                    return getDetailedLocation("PHARMACY BLOCK");

                case 6:
                    return getDetailedLocation("MANAGMENT BLOCK");

                case 7:
                    return getDetailedLocation("PARKING AREA");

                case 8:
                    return getDetailedLocation("SKILL LAB");

                case 9:
                    return getDetailedLocation("PLAYGROUND");

                case 10:
                    return getDetailedLocation("CANTEEN");

                case 11:
                    return getDetailedLocation("LIBRARY");

                case 12:
                    return getDetailedLocation("BOY'S HOSTEL 1");

                case 13:
                    return getDetailedLocation("BOY'S HOSTEL 2");

                case 14:
                    return getDetailedLocation("LABORATORY");

                case 15:

                    System.out.print("Enter location: ");

                    String otherLocation =
                            sc.nextLine();

                    if (!otherLocation.trim().equals("")) {
                        return otherLocation;
                    }

                    System.out.println(
                            "Location cannot be empty.");

                    break;

                case 16:
                    System.out.print("Scan/type QR location token (example LOC-MAIN): ");
                    String qrToken = sc.nextLine().trim();
                    String qrLocation = resolveLocationQrToken(qrToken);
                    if (qrLocation != null) return getDetailedLocation(qrLocation);
                    System.out.println("Unknown QR location code. Try again.");
                    break;

                case 17:
                    printCampusQrTokens();
                    break;

                default:

                    System.out.println(
                            "Please select 1 to 17.");
            }
        }
    }

    // =========================================================
    // FLOOR AND ROOM DETAILS
    // =========================================================

    static String getDetailedLocation(
            String building) {


        System.out.print(
                "Enter floor number "
                + "(0 if not applicable): ");


        int floor =
                readInt("");


        System.out.print(
                "Enter room number "
                + "(0 if not applicable): ");


        int room =
                readInt("");


        if (floor == 0 &&
            room == 0) {

            return building;
        }


        if (room == 0) {

            return building
                    + " - Floor "
                    + floor;
        }


        return building
                + " - Floor "
                + floor
                + " - Room "
                + room;
    }


    // =========================================================
    // 3 & 13. PRIORITY SCORE
    // =========================================================

    static int calculatePriorityScore(

            String type,

            int seriousInjury,

            int fireSpreading,

            int immediateDanger,

            int multiplePeople,

            int crowdedLocation) {


        int score = 0;


        // Serious injury = +40
        if (seriousInjury == 1) {

            score = score + 40;
        }


        // Fire = +40
        if (type.equals("Fire")) {

            score = score + 40;
        }


        // Immediate danger = +30
        if (immediateDanger == 1) {

            score = score + 30;
        }


        // Multiple people = +20
        if (multiplePeople == 1) {

            score = score + 20;
        }


        // Crowded location = +10
        if (crowdedLocation == 1) {

            score = score + 10;
        }


        // Fire spreading = +10
        if (fireSpreading == 1) {

            score = score + 10;
        }


        return score;
    }


    // =========================================================
    // PRIORITY CLASSIFICATION
    // =========================================================

    static String classifyPriority(

            int seriousInjury,

            int fireSpreading,

            int immediateDanger,

            int score) {


        if (seriousInjury == 1
                || fireSpreading == 1
                || immediateDanger == 1) {

            return "CRITICAL";
        }


        if (score >= 60) {

            return "HIGH";

        } else if (score >= 30) {

            return "MEDIUM";

        } else {

            return "LOW";
        }
    }


    // =========================================================
    // 8. AUTOMATIC TEAM ASSIGNMENT
    // =========================================================

    static String getTeam(String type) {
        // ResponseTeam subclasses override handles(); selection is polymorphic.
        return createResponseTeam(type).getTeamName();
    }


    // =========================================================
    // RECOMMENDED ACTION
    // =========================================================

    static String getRecommendedAction(
            String priority) {


        if (priority.equals("CRITICAL")) {

            return "Immediate response required";


        } else if (priority.equals("HIGH")) {

            return "Contact campus response team quickly";


        } else if (priority.equals("MEDIUM")) {

            return "Inform the responsible campus department";


        } else {

            return "Report to the concerned department";
        }
    }


    // =========================================================
    // 4. AUTOMATIC EMERGENCY CONTACTS
    // =========================================================

    static void emergencyContacts() {


        System.out.println(
                "\n========== EMERGENCY CONTACTS ==========");


        // These are DEMO numbers
        for (int i = 0; i < contactNames.length; i++) {
            System.out.println(padRight(contactNames[i], 24) + ": " + contactNumbers[i]);
        }


        System.out.println(
                "\nSelect emergency type for "
                + "recommended contact.");


        String type =
                chooseEmergencyType();


        System.out.println(
                "\n===== RECOMMENDED CONTACT =====");


        if (type.equals("Medical Emergency")
                || type.equals("Accident")) {


            System.out.println(
                    "Primary Contact   : "
                    + "Campus Medical Center");

            System.out.println(
                    "Phone             : " + contactNumbers[1]);

            System.out.println(
                    "Secondary Contact : "
                    + "Campus Security");

            System.out.println(
                    "Phone             : " + contactNumbers[0]);

            System.out.println(
                    "Emergency Service : 112");


        } else if (type.equals("Fire")) {


            System.out.println(
                    "Primary Contact   : "
                    + "Campus Security");

            System.out.println(
                    "Phone             : " + contactNumbers[0]);

            System.out.println(
                    "Secondary Contact : "
                    + "Emergency Services");

            System.out.println(
                    "Phone             : 112");


        } else if (type.equals("Security Threat")
                || type.equals("Missing Person")) {


            System.out.println(
                    "Primary Contact   : "
                    + "Campus Security");

            System.out.println(
                    "Phone             : 9000000001");

            System.out.println(
                    "Secondary Contact : "
                    + "Student Affairs");

            System.out.println(
                    "Phone             : " + contactNumbers[3]);


        } else if (type.equals("Electrical Problem")) {


            System.out.println(
                    "Primary Contact   : "
                    + "Campus Maintenance");

            System.out.println(
                    "Phone             : " + contactNumbers[2]);

            System.out.println(
                    "Secondary Contact : "
                    + "Campus Security");

            System.out.println(
                    "Phone             : 9000000001");


        } else {


            System.out.println(
                    "Primary Contact   : "
                    + "General Campus Office");

            System.out.println(
                    "Phone             : " + contactNumbers[4]);
        }
    }


    // =========================================================
    // 5. SOS MESSAGE
    // =========================================================

    static void generateSOS() {

        updateExpiredEmergencies();

        if (emergencyCount == 0) {

            System.out.println(
                    "\nNo emergency records available.");

            return;
        }


        System.out.print(
                "\nEnter Emergency ID: ");


        String id =
                sc.nextLine();


        int index =
                findById(id);


        if (index == -1) {

            System.out.println(
                    "Emergency ID not found.");

            return;
        }


        System.out.println(
                "\n=============== SOS MESSAGE ===============");


        System.out.println(
                "EMERGENCY ALERT");


        System.out.println(
                "--------------------------------------------");


        System.out.println(
                "Emergency ID : "
                + emergencyId[index]);


        System.out.println(
                "Type         : "
                + emergencyType[index]);


        System.out.println(
                "Location     : "
                + emergencyLocation[index]);


        System.out.println(
                "Reported By  : "
                + reporterName[index]);


        System.out.println(
                "Time         : "
                + emergencyTime[index]);


        System.out.println(
                "Priority     : "
                + emergencyPriority[index]);


        System.out.println(
                "Team         : "
                + assignedTeam[index]);


        System.out.println(
                "Status       : "
                + emergencyStatus[index]);


        System.out.println(
                "--------------------------------------------");


        System.out.println(
                "Please respond immediately.");


        System.out.println(
                "============================================");


        System.out.println(
                "Notification is simulated "
                + "in this project.");
    }


    // =========================================================
    // 6. EMERGENCY INSTRUCTIONS
    // =========================================================

    static void emergencyInstructions() {


        System.out.println(
                "\n=========== EMERGENCY INSTRUCTIONS ===========");


        System.out.println(
                "1. Medical Emergency");

        System.out.println(
                "2. Fire");

        System.out.println(
                "3. Accident");

        System.out.println(
                "4. Security Threat");

        System.out.println(
                "5. Missing Person");

        System.out.println(
                "6. Electrical Problem");

        System.out.println(
                "7. General Safety");


        int choice =
                readInt("Select emergency type: ");


        System.out.println();


        switch (choice) {


            case 1:

                System.out.println(
                        "MEDICAL EMERGENCY");

                System.out.println(
                        "- Stay calm.");

                System.out.println(
                        "- Keep the person safe.");

                System.out.println(
                        "- Contact the campus medical team.");

                System.out.println(
                        "- Inform campus security.");

                System.out.println(
                        "- Give the exact location.");

                break;


            case 2:

                System.out.println(
                        "FIRE");

                System.out.println(
                        "- Move away from the affected area.");

                System.out.println(
                        "- Alert nearby people.");

                System.out.println(
                        "- Use designated emergency exits.");

                System.out.println(
                        "- Contact campus security.");

                System.out.println(
                        "- Do not use elevators during a fire.");

                break;


            case 3:

                System.out.println(
                        "ACCIDENT");

                System.out.println(
                        "- Keep the injured person safe.");

                System.out.println(
                        "- Contact medical assistance.");

                System.out.println(
                        "- Inform campus security.");

                System.out.println(
                        "- Avoid unnecessary crowding.");

                break;


            case 4:

                System.out.println(
                        "SECURITY THREAT");

                System.out.println(
                        "- Move to a safe location.");

                System.out.println(
                        "- Avoid confrontation.");

                System.out.println(
                        "- Contact campus security.");

                System.out.println(
                        "- Give the exact location.");

                break;


            case 5:

                System.out.println(
                        "MISSING PERSON");

                System.out.println(
                        "- Inform campus security immediately.");

                System.out.println(
                        "- Provide the person's name and last known location.");

                System.out.println(
                        "- Do not spread unverified information.");

                break;


            case 6:

                System.out.println(
                        "ELECTRICAL PROBLEM");

                System.out.println(
                        "- Stay away from exposed wires.");

                System.out.println(
                        "- Do not touch damaged equipment.");

                System.out.println(
                        "- Keep others away from the area.");

                System.out.println(
                        "- Inform authorized maintenance staff.");

                break;


            case 7:

                System.out.println(
                        "GENERAL SAFETY");

                System.out.println(
                        "- Stay calm.");

                System.out.println(
                        "- Move to a safe area.");

                System.out.println(
                        "- Report the emergency.");

                System.out.println(
                        "- Follow campus authority instructions.");

                break;


            default:

                System.out.println(
                        "Invalid choice.");
        }
    }


    // =========================================================
    // 7. TRACK EMERGENCY
    // =========================================================

    static void trackEmergency() {

        updateExpiredEmergencies();

        if (emergencyCount == 0) {

            System.out.println(
                    "\nNo emergency records available.");

            return;
        }


        System.out.print(
                "\nEnter Emergency ID: ");


        String id =
                sc.nextLine();


        int index =
                findById(id);


        if (index == -1) {

            System.out.println(
                    "Emergency ID not found.");

            return;
        }


        printEmergency(index);
    }


    // =========================================================
    // 9. EMERGENCY HISTORY
    // =========================================================

    static void viewHistory() {


        if (emergencyCount == 0) {

            System.out.println(
                    "\nNo emergencies have been reported.");

            return;
        }


        System.out.println(
                "\n================ EMERGENCY HISTORY ================");


        for (int i = 0;
             i < emergencyCount;
             i++) {

            printEmergency(i);
        }
    }


    // =========================================================
    // 10. SEARCH EMERGENCY
    // =========================================================

    static void searchEmergency() {

        updateExpiredEmergencies();

        if (emergencyCount == 0) {

            System.out.println(
                    "No emergency records available.");

            return;
        }


        System.out.println(
                "\n===== SEARCH EMERGENCY =====");


        System.out.println(
                "1. Search by Emergency ID");


        System.out.println(
                "2. Search by Type");


        System.out.println(
                "3. Search by Location");


        System.out.println(
                "4. Search by Status");
        System.out.println(
                "5. Search by Student/Staff ID");


        int choice =
                readInt("Enter choice: ");


        System.out.print(
                "Enter search value: ");


        String value =
                sc.nextLine();


        boolean found = false;


        for (int i = 0;
             i < emergencyCount;
             i++) {


            boolean match = false;


            if (choice == 1) {

                match =
                        emergencyId[i]
                                .equalsIgnoreCase(value);


            } else if (choice == 2) {

                match =
                        emergencyType[i]
                                .equalsIgnoreCase(value);


            } else if (choice == 3) {

                match =
                        emergencyLocation[i]
                                .toLowerCase()
                                .contains(
                                        value.toLowerCase());


            } else if (choice == 4) {

                match =
                        emergencyStatus[i]
                                .equalsIgnoreCase(value);

            } else if (choice == 5) {
                match = studentId[i] != null && studentId[i].equalsIgnoreCase(value);

            } else {

                System.out.println(
                        "Invalid search option.");

                return;
            }


            if (match) {

                printEmergency(i);

                found = true;
            }
        }


        if (!found) {

            System.out.println(
                    "No matching emergency found.");
        }
    }


    // =========================================================
    // 11. ADMIN LOGIN (WITH ACCOUNT CREATION)
    // =========================================================

    static void adminLogin() {

        if (!new File(ADMIN_FILE).exists()) {
            System.out.println("No admin account found. Create the first Super Admin from the main menu.");
            return;
        }

        System.out.println("\n============= ADMIN LOGIN =============");
        int attempts = 3;

        while (attempts > 0) {
            System.out.print("Username: ");
            String username = sc.nextLine().trim();
            System.out.print("Password: ");
            String password = sc.nextLine();

            String[] account = findAdminAccount(username);
            boolean valid = false;
            if (account != null) {
                String enteredHash = hashPassword(password, account[2]);
                valid = enteredHash.equals(account[3]);
            }

            if (valid) {
                loggedInAdminUsername = account[0];
                loggedInAdminRole = account[1];
                currentUser = AdminFactory.create(loggedInAdminUsername, loggedInAdminRole);
                System.out.println("\nLogin successful. Role: " + loggedInAdminRole);
                System.out.println("User type: " + currentUser.getUserType());
                adminMenu();
                currentUser = null;
                loggedInAdminUsername = "";
                loggedInAdminRole = "";
                return;
            }

            attempts--;
            if (attempts > 0) {
                System.out.println("Invalid username or password. " + attempts + " attempt(s) left.");
            }
        }
        System.out.println("Too many failed attempts. Returning to main menu.");
    }


    // =========================================================
    // CREATE ADMIN ACCOUNT (MULTIPLE ROLE-BASED ACCOUNTS)
    // =========================================================

    static boolean createAdminAccount() {

        boolean firstAccount = !new File(ADMIN_FILE).exists() || new File(ADMIN_FILE).length() == 0;
        if (!firstAccount
                && !(currentUser instanceof AdminUser
                && currentUser.canCreateAdminAccounts())) {
            System.out.println("Only the Super Admin can create additional admin accounts.");
            return false;
        }

        System.out.println("\n========= CREATE ADMIN ACCOUNT =========");
        String username;
        while (true) {
            System.out.print("Choose a username: ");
            username = sc.nextLine().trim();
            if (username.isEmpty()) {
                System.out.println("Username cannot be empty.");
            } else if (username.contains("|") || username.contains(" ")) {
                System.out.println("Username cannot contain spaces or '|'.");
            } else if (findAdminAccount(username) != null) {
                System.out.println("That username already exists.");
            } else {
                break;
            }
        }

        String role = "SUPER_ADMIN";
        if (!firstAccount) {
            System.out.println("Select administrator role:");
            System.out.println("1. SECURITY_ADMIN");
            System.out.println("2. MEDICAL_ADMIN");
            System.out.println("3. MAINTENANCE_ADMIN");
            System.out.println("4. SUPER_ADMIN");
            int roleChoice = readInt("Role: ");
            switch (roleChoice) {
                case 1: role = "SECURITY_ADMIN"; break;
                case 2: role = "MEDICAL_ADMIN"; break;
                case 3: role = "MAINTENANCE_ADMIN"; break;
                case 4: role = "SUPER_ADMIN"; break;
                default:
                    System.out.println("Invalid role.");
                    return false;
            }
        }

        String password;
        while (true) {
            System.out.print("Choose a password (min 8 characters): ");
            password = sc.nextLine();
            if (password.length() < 8) {
                System.out.println("Password must contain at least 8 characters.");
                continue;
            }
            System.out.print("Confirm password: ");
            String confirm = sc.nextLine();
            if (!password.equals(confirm)) {
                System.out.println("Passwords do not match. Try again.");
                continue;
            }
            break;
        }

        byte[] saltBytes = new byte[16];
        new SecureRandom().nextBytes(saltBytes);
        String salt = Base64.getEncoder().encodeToString(saltBytes);
        String hash = hashPassword(password, salt);
        if (hash.isEmpty()) {
            System.out.println("Error while securing the password.");
            return false;
        }

        try (FileWriter writer = new FileWriter(ADMIN_FILE, true)) {
            writer.write(cleanText(username) + "|" + role + "|" + salt + "|" + hash + System.lineSeparator());
            System.out.println("\nAdmin account created successfully.");
            return true;
        } catch (Exception e) {
            System.out.println("Error while saving admin account.");
            return false;
        }
    }


    // Returns {username, role, salt, hash}; supports the old 3-column account format.
    static String[] findAdminAccount(String username) {
        try (Scanner fileScanner = new Scanner(new File(ADMIN_FILE))) {
            while (fileScanner.hasNextLine()) {
                String[] data = fileScanner.nextLine().split("\\|", -1);
                if (data.length == 3 && data[0].equalsIgnoreCase(username)) {
                    return new String[]{data[0], "SUPER_ADMIN", data[1], data[2]};
                }
                if (data.length >= 4 && data[0].equalsIgnoreCase(username)) {
                    return new String[]{data[0], data[1], data[2], data[3]};
                }
            }
        } catch (Exception e) {
            return null;
        }
        return null;
    }


    static String[] loadAdminAccount() {
        try (Scanner fileScanner = new Scanner(new File(ADMIN_FILE))) {
            if (!fileScanner.hasNextLine()) return null;
            String[] data = fileScanner.nextLine().split("\\|", -1);
            if (data.length == 3) return new String[]{data[0], "SUPER_ADMIN", data[1], data[2]};
            if (data.length >= 4) return new String[]{data[0], data[1], data[2], data[3]};
        } catch (Exception e) {
            return null;
        }
        return null;
    }


    // =========================================================
    // PASSWORD HASHING (SHA-256 + salt)
    // =========================================================

    static String hashPassword(String password, String salt) {

        try {

            MessageDigest md = MessageDigest.getInstance("SHA-256");

            md.update(Base64.getDecoder().decode(salt));

            byte[] hashed = md.digest(password.getBytes("UTF-8"));

            return Base64.getEncoder().encodeToString(hashed);

        } catch (Exception e) {

            return "";
        }
    }


    // =========================================================
    // ADMIN MENU
    // =========================================================

    static void adminMenu() {

        int choice;
        do {
            System.out.println("\n=============== ADMIN MENU ===============");
            System.out.println("Logged in : " + loggedInAdminUsername + " (" + loggedInAdminRole + ")");
            System.out.println("1. View All Emergencies");
            System.out.println("2. Search Emergency");
            System.out.println("3. Update Emergency Status");
            System.out.println("4. Change Assigned Team");
            System.out.println("5. View Statistics");
            System.out.println("6. Campus Safety Analysis / Heatmap");
            System.out.println("7. Create Additional Admin Account");
            System.out.println("8. Notification Centre");
            System.out.println("9. Analytics Dashboard");
            System.out.println("10. Incident Investigation / Feedback");
            System.out.println("11. Backup, Restore and CSV Export");
            System.out.println("12. View QR Location Tokens");
            System.out.println("13. Manage Emergency Contacts");
            System.out.println("14. Monthly Emergency Report");
            System.out.println("15. Remove Resolved Emergency");
            System.out.println("16. Logout");
            choice = readInt("Enter choice: ");

            switch (choice) {
                case 1: viewHistory(); break;
                case 2: searchEmergency(); break;
                case 3: updateStatus(); break;
                case 4: changeTeam(); break;
                case 5: showStatistics(); break;
                case 6: safetyAnalysis(); break;
                case 7: createAdminAccount(); break;
                case 8: viewNotificationCentre(); break;
                case 9: analyticsDashboard(); break;
                case 10: investigationAndFeedback(); break;
                case 11: backupRestoreExportMenu(); break;
                case 12: printCampusQrTokens(); break;
                case 13: manageEmergencyContacts(); break;
                case 14: monthlyEmergencyReport(); break;
                case 15: removeResolvedEmergencyMenu(); break;
                case 16: System.out.println("Logged out."); break;
                default: System.out.println("Invalid choice.");
            }
        } while (choice != 16);
    }


    // =========================================================
    // UPDATE EMERGENCY STATUS
    // =========================================================

    static void updateStatus() {


        if (emergencyCount == 0) {

            System.out.println(
                    "No emergency records available.");

            return;
        }


        System.out.print(
                "\nEnter Emergency ID: ");


        String id =
                sc.nextLine();


        int index =
                findById(id);


        if (index == -1) {

            System.out.println(
                    "Emergency ID not found.");

            return;
        }

        if (!canManageEmergency(index)) {
            System.out.println("Your administrator role cannot manage this emergency type.");
            return;
        }


        System.out.println(
                "\nCurrent Status: "
                + emergencyStatus[index]);


        System.out.println(
                "1. REPORTED");


        System.out.println(
                "2. ACKNOWLEDGED");


        System.out.println(
                "3. RESPONDING");


        System.out.println(
                "4. RESOLVED");


        int choice =
                readInt("Select new status: ");


        switch (choice) {


            case 1:

                emergencyStatus[index] =
                        "REPORTED";

                break;


            case 2:
                emergencyStatus[index] = "ACKNOWLEDGED";
                if (acknowledgedTime[index] == null || acknowledgedTime[index].isEmpty()) {
                    acknowledgedTime[index] = getCurrentTime();
                }
                break;


            case 3:
                emergencyStatus[index] = "RESPONDING";
                if (acknowledgedTime[index] == null || acknowledgedTime[index].isEmpty()) {
                    acknowledgedTime[index] = getCurrentTime();
                }
                if (respondingTime[index] == null || respondingTime[index].isEmpty()) {
                    respondingTime[index] = getCurrentTime();
                }
                break;


            case 4:
                emergencyStatus[index] = "RESOLVED";
                resolvedTime[index] = getCurrentTime();
                break;


            default:

                System.out.println(
                        "Invalid status.");

                return;
        }


        // Save updated status and record response milestones.
        saveData();
        logNotification("STATUS UPDATE", emergencyId[index],
                "Status changed to " + emergencyStatus[index]);

        if ("RESOLVED".equals(emergencyStatus[index]) && feedbackRating[index] == 0) {
            collectEmergencyFeedback(index);
        }

        System.out.println(
                "Status updated and saved successfully.");
    }


    // =========================================================
    // CHANGE ASSIGNED TEAM
    // =========================================================

    static void changeTeam() {


        if (emergencyCount == 0) {

            System.out.println(
                    "No emergency records available.");

            return;
        }


        System.out.print(
                "\nEnter Emergency ID: ");


        String id =
                sc.nextLine();


        int index =
                findById(id);


        if (index == -1) {

            System.out.println(
                    "Emergency ID not found.");

            return;
        }

        boolean mayReassign = currentUser instanceof AdminUser
                ? currentUser.canReassignTeams()
                : ("SUPER_ADMIN".equals(loggedInAdminRole)
                || "SECURITY_ADMIN".equals(loggedInAdminRole));
        if (!mayReassign) {
            System.out.println("Only Super Admin or Security Admin can reassign response teams.");
            return;
        }


        System.out.println(
                "\n1. Campus Medical Team");


        System.out.println(
                "2. Security / Fire Response Team");


        System.out.println(
                "3. Campus Security Team");


        System.out.println(
                "4. Security / Student Affairs Team");


        System.out.println(
                "5. Electrical Maintenance Team");


        System.out.println(
                "6. Campus Administration Team");


        int choice =
                readInt("Select team: ");


        switch (choice) {


            case 1:

                assignedTeam[index] =
                        "Campus Medical Team";

                break;


            case 2:

                assignedTeam[index] =
                        "Security / Fire Response Team";

                break;


            case 3:

                assignedTeam[index] =
                        "Campus Security Team";

                break;


            case 4:

                assignedTeam[index] =
                        "Security / Student Affairs Team";

                break;


            case 5:

                assignedTeam[index] =
                        "Electrical Maintenance Team";

                break;


            case 6:

                assignedTeam[index] =
                        "Campus Administration Team";

                break;


            default:

                System.out.println(
                        "Invalid team choice.");

                return;
        }


        // Save updated team
        saveData();
        logNotification("TEAM REASSIGNED", emergencyId[index],
                "New assigned team: " + assignedTeam[index]);

        System.out.println(
                "Assigned team updated and saved successfully.");
    }


    // =========================================================
    // 12. STATISTICS
    // =========================================================

    static void showStatistics() {

        updateExpiredEmergencies();

        int medical = 0;
        int fire = 0;
        int accident = 0;
        int security = 0;
        int missing = 0;
        int electrical = 0;
        int other = 0;


        int reported = 0;
        int acknowledged = 0;
        int responding = 0;
        int resolved = 0;


        int critical = 0;
        int high = 0;
        int medium = 0;
        int low = 0;


        for (int i = 0;
             i < emergencyCount;
             i++) {


            // Emergency type

            if (emergencyType[i]
                    .equals("Medical Emergency")) {

                medical++;

            } else if (emergencyType[i]
                    .equals("Fire")) {

                fire++;

            } else if (emergencyType[i]
                    .equals("Accident")) {

                accident++;

            } else if (emergencyType[i]
                    .equals("Security Threat")) {

                security++;

            } else if (emergencyType[i]
                    .equals("Missing Person")) {

                missing++;

            } else if (emergencyType[i]
                    .equals("Electrical Problem")) {

                electrical++;

            } else {

                other++;
            }


            // Status

            if (emergencyStatus[i]
                    .equals("REPORTED")) {

                reported++;

            } else if (emergencyStatus[i]
                    .equals("ACKNOWLEDGED")) {

                acknowledged++;

            } else if (emergencyStatus[i]
                    .equals("RESPONDING")) {

                responding++;

            } else if (isResolvedStatus(emergencyStatus[i])) {

                resolved++;
            }


            // Priority

            if (emergencyPriority[i]
                    .equals("CRITICAL")) {

                critical++;

            } else if (emergencyPriority[i]
                    .equals("HIGH")) {

                high++;

            } else if (emergencyPriority[i]
                    .equals("MEDIUM")) {

                medium++;

            } else {

                low++;
            }
        }


        System.out.println(
                "\n============= EMERGENCY STATISTICS =============");


        System.out.println(
                "Total Emergencies : "
                + emergencyCount);


        System.out.println();


        System.out.println(
                "Medical           : "
                + medical);


        System.out.println(
                "Fire              : "
                + fire);


        System.out.println(
                "Accident          : "
                + accident);


        System.out.println(
                "Security          : "
                + security);


        System.out.println(
                "Missing Person    : "
                + missing);


        System.out.println(
                "Electrical        : "
                + electrical);


        System.out.println(
                "Other             : "
                + other);


        System.out.println();


        System.out.println(
                "REPORTED          : "
                + reported);


        System.out.println(
                "ACKNOWLEDGED      : "
                + acknowledged);


        System.out.println(
                "RESPONDING        : "
                + responding);


        System.out.println(
                "RESOLVED          : "
                + resolved);


        System.out.println();


        System.out.println(
                "CRITICAL          : "
                + critical);


        System.out.println(
                "HIGH              : "
                + high);


        System.out.println(
                "MEDIUM            : "
                + medium);


        System.out.println(
                "LOW               : "
                + low);


        System.out.println();


        if (emergencyCount > 0) {

            showMostCommonType();

            showMostReportedLocation();
        }


        System.out.println(
                "=================================================");
    }


    // =========================================================
    // MOST COMMON EMERGENCY
    // =========================================================

    static void showMostCommonType() {


        String[] types = {

                "Medical Emergency",
                "Fire",
                "Accident",
                "Security Threat",
                "Missing Person",
                "Electrical Problem",
                "Other"
        };


        int highestCount = 0;

        String mostCommon =
                "None";


        for (int i = 0;
             i < types.length;
             i++) {


            int count = 0;


            for (int j = 0;
                 j < emergencyCount;
                 j++) {


                if (emergencyType[j]
                        .equals(types[i])) {

                    count++;
                }
            }


            if (count > highestCount) {

                highestCount = count;

                mostCommon = types[i];
            }
        }


        System.out.println(
                "Most common emergency : "
                + mostCommon);
    }


    // =========================================================
    // MOST REPORTED LOCATION
    // =========================================================

    static void showMostReportedLocation() {


        String[] locations = {
                "MAIN BLOCK", "CMM BLOCK", "POLYTECHNIC BLOCK", "NURSING BLOCK",
                "PHARMACY BLOCK", "MANAGMENT BLOCK", "PARKING AREA", "SKILL LAB",
                "PLAYGROUND", "CANTEEN", "LIBRARY", "BOY'S HOSTEL 1", "BOY'S HOSTEL 2", "LABORATORY"
        };


        int highestCount = 0;

        String mostReported =
                "None";


        for (int i = 0;
             i < locations.length;
             i++) {


            int count = 0;


            for (int j = 0;
                 j < emergencyCount;
                 j++) {


                if (emergencyLocation[j] != null
                        && emergencyLocation[j].toUpperCase().contains(locations[i].toUpperCase())) {

                    count++;
                }
            }


            if (count > highestCount) {

                highestCount = count;

                mostReported =
                        locations[i];
            }
        }


        System.out.println(
                "Most reported location: "
                + mostReported);
    }


    // =========================================================
    // 15. CAMPUS SAFETY ANALYSIS
    // =========================================================

    static void safetyAnalysis() {


        String[] buildings = {
                "MAIN BLOCK", "CMM BLOCK", "POLYTECHNIC BLOCK", "NURSING BLOCK",
                "PHARMACY BLOCK", "MANAGMENT BLOCK", "PARKING AREA", "SKILL LAB",
                "PLAYGROUND", "CANTEEN", "LIBRARY", "BOY'S HOSTEL 1", "BOY'S HOSTEL 2", "LABORATORY"
        };


        int highestCount = 0;

        String highestBuilding =
                "None";


        System.out.println(
                "\n========== CAMPUS SAFETY ANALYSIS ==========");


        System.out.println(
                "Building                    Incidents");


        System.out.println(
                "--------------------------------------------");


        for (int i = 0;
             i < buildings.length;
             i++) {


            int count = 0;


            for (int j = 0;
                 j < emergencyCount;
                 j++) {


                if (emergencyLocation[j] != null
                        && emergencyLocation[j].toUpperCase().contains(buildings[i].toUpperCase())) {

                    count++;
                }
            }


            System.out.println(
                    padRight(
                            buildings[i],
                            28)
                    + count);
            System.out.print("  ");
            for (int bar = 0; bar < Math.min(count, 40); bar++) System.out.print("#");
            System.out.println();


            if (count > highestCount) {

                highestCount =
                        count;

                highestBuilding =
                        buildings[i];
            }
        }


        System.out.println(
                "--------------------------------------------");


        System.out.println(
                "Highest incident location: "
                + highestBuilding);


        System.out.println(
                "============================================");
    }


    // =========================================================
    // 16. EMERGENCY DRILL MODE
    // =========================================================

    static void emergencyDrill() {


        System.out.println(
                "\n============= EMERGENCY DRILL =============");


        System.out.println(
                "This is a simulation for college demonstration.");


        System.out.println(
                "1. Fire Drill");


        System.out.println(
                "2. Medical Drill");


        System.out.println(
                "3. Evacuation Drill");


        System.out.println(
                "4. Security Drill");


        int choice =
                readInt("Select drill: ");


        System.out.print(
                "Enter number of participants: ");


        int participants =
                readInt("");


        if (participants < 1) {

            participants = 1;
        }


        System.out.print(
                "Enter starting time "
                + "(example 10:00 AM): ");


        String startTime =
                sc.nextLine();


        System.out.println(
                "\nDRILL STARTED");


        System.out.println(
                "Participants: "
                + participants);


        System.out.println(
                "Starting Time: "
                + startTime);


        switch (choice) {


            case 1:

                fireDrill(
                        participants);

                break;


            case 2:

                System.out.println(
                        "Medical team arrival "
                        + "simulation completed.");

                System.out.println(
                        "First aid point: "
                        + "Campus Medical Center");

                System.out.println(
                        "Drill Complete.");

                break;


            case 3:

                evacuationDrill(
                        participants);

                break;


            case 4:

                System.out.println(
                        "Security alert simulation completed.");

                System.out.println(
                        "Safe assembly area: Main Ground");

                System.out.println(
                        "Drill Complete.");

                break;


            default:

                System.out.println(
                        "Invalid drill choice.");
        }
    }


    // =========================================================
    // FIRE DRILL
    // =========================================================

    static void fireDrill(
            int participants) {


        int exitA =
                participants / 3;


        int exitB =
                participants / 3;


        int exitC =
                participants
                - exitA
                - exitB;


        System.out.println(
                "\nFIRE DRILL STARTED");


        System.out.println(
                "Exit A -> "
                + exitA
                + " participants");


        System.out.println(
                "Exit B -> "
                + exitB
                + " participants");


        System.out.println(
                "Exit C -> "
                + exitC
                + " participants");


        System.out.println(
                "Simulation Complete.");
    }


    // =========================================================
    // EVACUATION DRILL
    // =========================================================

    static void evacuationDrill(
            int participants) {


        int exitA =
                participants / 2;


        int exitB =
                participants - exitA;


        System.out.println(
                "\nEVACUATION DRILL STARTED");


        System.out.println(
                "Exit A -> "
                + exitA
                + " participants");


        System.out.println(
                "Exit B -> "
                + exitB
                + " participants");


        System.out.println(
                "Simulation Complete.");
    }


    // =========================================================
    // 17. EVACUATION ASSISTANT
    // =========================================================

    static void evacuationAssistant() {
        System.out.println("\n========== EVACUATION ASSISTANT ==========");
        String[] buildings = {"MAIN BLOCK", "CMM BLOCK", "POLYTECHNIC BLOCK", "NURSING BLOCK",
                "PHARMACY BLOCK", "MANAGMENT BLOCK", "PARKING AREA", "SKILL LAB", "PLAYGROUND",
                "CANTEEN", "LIBRARY", "BOY'S HOSTEL 1", "BOY'S HOSTEL 2", "LABORATORY"};
        for (int i = 0; i < buildings.length; i++) System.out.println((i + 1) + ". " + buildings[i]);
        int choice = readInt("Select your current location: ");
        if (choice < 1 || choice > buildings.length) {
            System.out.println("Invalid location.");
            return;
        }
        String building = buildings[choice - 1];
        System.out.println("\nCurrent Location: " + building);
        System.out.println("Recommended Exit : " + recommendedExit(building));
        System.out.println("Move calmly to the designated safe area. Follow campus emergency staff instructions.");
    }


    // =========================================================
    // RECOMMENDED EXIT
    // =========================================================

    static String recommendedExit(String building) {
        if (building == null) return "Follow campus safety staff instructions.";
        String b = building.toUpperCase();
        if (b.contains("HOSTEL")) return "Use the marked hostel emergency staircase and proceed to the hostel assembly point.";
        if (b.contains("LABORATORY") || b.contains("SKILL LAB")) return "Switch off equipment only if safe; use the nearest marked laboratory exit.";
        if (b.contains("PARKING")) return "Move away from vehicles to the marked open assembly point.";
        if (b.contains("PLAYGROUND")) return "Move to the designated campus assembly area and keep access routes clear.";
        if (b.contains("CANTEEN")) return "Use the nearest marked canteen exit and move to the open assembly area.";
        if (b.contains("LIBRARY")) return "Use the nearest marked library exit and proceed to the campus assembly area.";
        return "Use the nearest marked emergency exit and proceed to the campus assembly area.";
    }


    // =========================================================
    // 14. DUPLICATE DETECTION
    // =========================================================

    static int findDuplicate(
            String type,
            String location) {


        for (int i = 0;
             i < emergencyCount;
             i++) {


            boolean sameType =
                    emergencyType[i]
                            .equals(type);


            boolean sameLocation =
                    emergencyLocation[i]
                            .equalsIgnoreCase(location);


            boolean notResolved =
                    !isResolvedStatus(emergencyStatus[i]);


            if (sameType &&
                sameLocation &&
                notResolved) {

                return i;
            }
        }


        return -1;
    }


    // =========================================================
    // FIND EMERGENCY BY ID
    // =========================================================

    static int findById(String id) {
        // First consult the encapsulated object repository.
        EmergencyReport found = emergencyRepository.findById(id);
        if (found != null) {
            for (int i = 0; i < emergencyCount; i++) {
                if (emergencyId[i] != null
                        && emergencyId[i].equalsIgnoreCase(found.getId())) return i;
            }
        }

        // Legacy array fallback supports any unsaved in-memory entry.
        for (int i = 0; i < emergencyCount; i++) {
            if (emergencyId[i] != null && emergencyId[i].equalsIgnoreCase(id)) return i;
        }
        return -1;
    }


    // =========================================================
    // PRINT EMERGENCY DETAILS
    // =========================================================

    static void printEmergency(
            int index) {

        updateExpiredEmergencies();

        System.out.println(
                "\n-----------------------------------------------");


        EmergencyReport reportObject = emergencyRepository.findById(emergencyId[index]);

        // Getters expose private report data safely (encapsulation).
        System.out.println("Emergency ID   : "
                + (reportObject == null ? emergencyId[index] : reportObject.getId()));
        System.out.println("Reported By    : "
                + (reportObject == null ? reporterName[index] : reportObject.getReporterName()));
        System.out.println("Type           : "
                + (reportObject == null ? emergencyType[index] : reportObject.getEmergencyType()));
        System.out.println("Location       : "
                + (reportObject == null ? emergencyLocation[index] : reportObject.getLocation()));
        System.out.println("Time           : "
                + (reportObject == null ? emergencyTime[index] : reportObject.getReportedAt()));
        System.out.println("Priority Score : "
                + (reportObject == null ? priorityScore[index] : reportObject.getPriorityScore()));
        System.out.println("Priority       : "
                + (reportObject == null ? emergencyPriority[index] : reportObject.getPriority()));
        System.out.println("Assigned Team  : "
                + (reportObject == null ? assignedTeam[index] : reportObject.getAssignedTeam()));
        System.out.println("Status         : "
                + (reportObject == null ? emergencyStatus[index] : reportObject.getStatus()));
        if (studentId[index] != null && !studentId[index].isEmpty()) {
            System.out.println("Student/Staff ID: " + studentId[index]);
        }
        if (reportEpochMillis[index] > 0 && !isResolvedStatus(emergencyStatus[index])) {
            long elapsed = System.currentTimeMillis() - reportEpochMillis[index];
            System.out.println("Elapsed Time   : " + formatDuration(elapsed));
            long escalationRemaining = Math.max(0L, ESCALATION_DELAY_MILLIS - elapsed);
            long reviewRemaining = Math.max(0L, TEN_MINUTE_REVIEW_MILLIS - elapsed);
            System.out.println("Escalation     : " + (escalationNotified[index]
                    ? "ALERT SENT" : "in " + formatDuration(escalationRemaining)));
            System.out.println("10-min Review  : " + (tenMinuteReviewNotified[index]
                    ? "REVIEW REQUIRED" : "in " + formatDuration(reviewRemaining)));
        }
        if (acknowledgedTime[index] != null && !acknowledgedTime[index].isEmpty()) {
            System.out.println("Acknowledged   : " + acknowledgedTime[index]);
        }
        if (respondingTime[index] != null && !respondingTime[index].isEmpty()) {
            System.out.println("Team Responded : " + respondingTime[index]);
        }
        if (resolvedTime[index] != null && !resolvedTime[index].isEmpty()) {
            System.out.println("Resolved At    : " + resolvedTime[index]);
        }
        if (acknowledgedTime[index] != null && !acknowledgedTime[index].isEmpty()) {
            long acknowledgedMillis = parseReportTime(acknowledgedTime[index]);
            if (acknowledgedMillis > 0 && reportEpochMillis[index] > 0) {
                System.out.println("Time to Acknowledge: " + formatDuration(acknowledgedMillis - reportEpochMillis[index]));
            }
        }
        if (resolvedTime[index] != null && !resolvedTime[index].isEmpty()
                && reportEpochMillis[index] > 0) {
            long resolvedMillis = parseReportTime(resolvedTime[index]);
            if (resolvedMillis > 0) {
                System.out.println("Total Resolution Time: " + formatDuration(resolvedMillis - reportEpochMillis[index]));
            }
        }
        if (attachmentPath[index] != null && !attachmentPath[index].isEmpty()) {
            System.out.println("Attachment     : " + attachmentPath[index]);
        }
        if (feedbackRating[index] > 0) {
            System.out.println("Feedback       : " + feedbackRating[index] + "/5 - " + feedbackText[index]);
        }

        if (AUTO_CLEARED_STATUS.equals(emergencyStatus[index])) {
            System.out.println(
                    "Resolution     : Emergency has been cleared; everything has been settled.");
        }

        System.out.println(
                "-----------------------------------------------");
    }


    // =========================================================
    // SAVE DATA TO LOCAL FILE
    // =========================================================

    static synchronized void saveData() {
        syncEmergencyObjects();
        try (FileWriter writer = new FileWriter(DATA_FILE)) {
            for (int i = 0; i < emergencyCount; i++) {
                // First 9 fields retain the original format; extra fields extend it.
                writer.write(cleanText(emergencyId[i]) + "|"
                        + cleanText(reporterName[i]) + "|"
                        + cleanText(emergencyType[i]) + "|"
                        + cleanText(emergencyLocation[i]) + "|"
                        + cleanText(emergencyTime[i]) + "|"
                        + priorityScore[i] + "|"
                        + cleanText(emergencyPriority[i]) + "|"
                        + cleanText(assignedTeam[i]) + "|"
                        + cleanText(emergencyStatus[i]) + "|"
                        + reportEpochMillis[i] + "|"
                        + cleanText(studentId[i]) + "|"
                        + cleanText(acknowledgedTime[i]) + "|"
                        + cleanText(respondingTime[i]) + "|"
                        + cleanText(resolvedTime[i]) + "|"
                        + cleanText(attachmentPath[i]) + "|"
                        + cleanText(investigationNotes[i]) + "|"
                        + feedbackRating[i] + "|"
                        + cleanText(feedbackText[i]) + "|"
                        + escalationNotified[i] + "|"
                        + tenMinuteReviewNotified[i]
                        + System.lineSeparator());
            }
        } catch (Exception e) {
            System.out.println("Error while saving data: " + e.getMessage());
        }

        saveIdCounter();

        // Also keep the readable report file (emergengy.txt) up to date.
        writeReportsTextFile();
    }


    // =========================================================
    // SAVE ALL REPORTS TO emergengy.txt (READABLE TEXT FILE)
    // =========================================================

    static synchronized void writeReportsTextFile() {
        String nl = System.lineSeparator();
        try (FileWriter writer = new FileWriter(REPORTS_TEXT_FILE)) {
            writer.write("===============================================" + nl);
            writer.write("   SMART CAMPUS EMERGENCY REPORTS" + nl);
            writer.write("===============================================" + nl);
            writer.write("Total reports : " + emergencyCount + nl);
            writer.write("Last updated  : " + getCurrentTime() + nl);
            writer.write(autoProgressDescription() + nl);
            writer.write("===============================================" + nl + nl);

            for (int i = 0; i < emergencyCount; i++) {
                writer.write("Report No. " + (i + 1) + nl);
                for (String line : reportLines(i, true)) {
                    writer.write(line + nl);
                }
            }
        } catch (Exception e) {
            System.out.println("Error while writing " + REPORTS_TEXT_FILE + ": " + e.getMessage());
        }
    }


    // =========================================================
    // LOAD DATA FROM LOCAL FILE
    // =========================================================

    static void loadData() {
        try {
            File file = new File(DATA_FILE);
            if (!file.exists()) return;

            int highestId = 1000;
            try (Scanner fileScanner = new Scanner(file)) {
                while (fileScanner.hasNextLine() && emergencyCount < MAX_REPORTS) {
                    String line = fileScanner.nextLine();
                    if (line.trim().isEmpty()) continue;
                    String[] data = line.split("\\|", -1);
                    if (data.length < 9) continue;

                    int i = emergencyCount;
                    emergencyId[i] = data[0];
                    reporterName[i] = data[1];
                    emergencyType[i] = data[2];
                    emergencyLocation[i] = data[3];
                    emergencyTime[i] = data[4];
                    priorityScore[i] = parseIntSafe(data[5], 0);
                    emergencyPriority[i] = data[6];
                    assignedTeam[i] = data[7];
                    emergencyStatus[i] = data[8];

                    reportEpochMillis[i] = data.length > 9 ? parseLongSafe(data[9], 0L) : parseReportTime(data[4]);
                    studentId[i] = data.length > 10 ? data[10] : "";
                    acknowledgedTime[i] = data.length > 11 ? data[11] : "";
                    respondingTime[i] = data.length > 12 ? data[12] : "";
                    resolvedTime[i] = data.length > 13 ? data[13] : "";
                    attachmentPath[i] = data.length > 14 ? data[14] : "";
                    investigationNotes[i] = data.length > 15 ? data[15] : "";
                    feedbackRating[i] = data.length > 16 ? parseIntSafe(data[16], 0) : 0;
                    feedbackText[i] = data.length > 17 ? data[17] : "";
                    escalationNotified[i] = data.length > 18 && Boolean.parseBoolean(data[18]);
                    tenMinuteReviewNotified[i] = data.length > 19 && Boolean.parseBoolean(data[19]);

                    if (data[0].startsWith("EMG")) {
                        try {
                            highestId = Math.max(highestId, Integer.parseInt(data[0].substring(3)));
                        } catch (Exception ignored) { }
                    }
                    emergencyCount++;
                }
            }
            nextId = highestId + 1;
            int savedCursor = loadIdCounter();
            if (savedCursor >= ID_FIRST && savedCursor < ID_FIRST + MAX_REPORTS) nextId = savedCursor;
            syncEmergencyObjects();
            System.out.println(emergencyCount + " previous emergency record(s) loaded.");
        } catch (Exception e) {
            System.out.println("Error while loading saved data: " + e.getMessage());
        }
    }



    // =========================================================
    // EMERGENCY ID POOL AND REMOVAL OF RESOLVED EMERGENCIES
    // =========================================================

    static boolean idInUse(String id) {
        for (int i = 0; i < emergencyCount; i++) {
            if (emergencyId[i] != null && emergencyId[i].equalsIgnoreCase(id)) return true;
        }
        return false;
    }


    // IDs are handed out in order (EMG1001, EMG1002 ... EMG2000). After 1000 IDs have been
    // issued the counter wraps around and gives out IDs that are free again because their
    // emergency was removed. An ID that is still in use is never given out twice.
    static synchronized String allocateEmergencyId() {
        for (int tries = 0; tries < MAX_REPORTS; tries++) {
            if (nextId < ID_FIRST || nextId >= ID_FIRST + MAX_REPORTS) nextId = ID_FIRST;
            String candidate = "EMG" + nextId;
            nextId++;
            if (!idInUse(candidate)) return candidate;
        }
        return null;
    }


    static void saveIdCounter() {
        try (FileWriter writer = new FileWriter(ID_COUNTER_FILE)) {
            writer.write(String.valueOf(nextId));
        } catch (Exception e) {
            System.out.println("Error while saving the ID counter: " + e.getMessage());
        }
    }


    static int loadIdCounter() {
        try {
            File f = new File(ID_COUNTER_FILE);
            if (!f.exists()) return -1;
            return Integer.parseInt(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).trim());
        } catch (Exception e) {
            return -1;
        }
    }


    // Removes one RESOLVED emergency from the active list, emergency_data.txt and emergengy.txt.
    // A full copy is appended to removed_emergencies.txt first, so there is still a record
    // (the ID can be reassigned to a different emergency later).
    static synchronized boolean removeResolvedEmergency(int index, String removedBy) {
        if (index < 0 || index >= emergencyCount) return false;
        if (!isResolvedStatus(emergencyStatus[index])) return false;

        String id = emergencyId[index];
        try (FileWriter writer = new FileWriter(REMOVED_FILE, true)) {
            String nl = System.lineSeparator();
            writer.write("Removed At       : " + getCurrentTime() + nl);
            writer.write("Removed By       : " + cleanText(removedBy) + nl);
            for (String line : reportLines(index, true)) writer.write(line + nl);
            writer.write(nl);
        } catch (Exception e) {
            System.out.println("Could not write " + REMOVED_FILE + ", nothing was removed: " + e.getMessage());
            return false;
        }

        // Shift every later record up by one place.
        for (int i = index; i < emergencyCount - 1; i++) {
            emergencyId[i] = emergencyId[i + 1];
            reporterName[i] = reporterName[i + 1];
            emergencyType[i] = emergencyType[i + 1];
            emergencyLocation[i] = emergencyLocation[i + 1];
            emergencyTime[i] = emergencyTime[i + 1];
            emergencyPriority[i] = emergencyPriority[i + 1];
            emergencyStatus[i] = emergencyStatus[i + 1];
            assignedTeam[i] = assignedTeam[i + 1];
            priorityScore[i] = priorityScore[i + 1];
            reportEpochMillis[i] = reportEpochMillis[i + 1];
            studentId[i] = studentId[i + 1];
            acknowledgedTime[i] = acknowledgedTime[i + 1];
            respondingTime[i] = respondingTime[i + 1];
            resolvedTime[i] = resolvedTime[i + 1];
            attachmentPath[i] = attachmentPath[i + 1];
            investigationNotes[i] = investigationNotes[i + 1];
            feedbackRating[i] = feedbackRating[i + 1];
            feedbackText[i] = feedbackText[i + 1];
            escalationNotified[i] = escalationNotified[i + 1];
            tenMinuteReviewNotified[i] = tenMinuteReviewNotified[i + 1];
        }
        int last = emergencyCount - 1;
        emergencyId[last] = null;
        reporterName[last] = null;
        emergencyType[last] = null;
        emergencyLocation[last] = null;
        emergencyTime[last] = null;
        emergencyPriority[last] = null;
        emergencyStatus[last] = null;
        assignedTeam[last] = null;
        priorityScore[last] = 0;
        reportEpochMillis[last] = 0L;
        studentId[last] = null;
        acknowledgedTime[last] = null;
        respondingTime[last] = null;
        resolvedTime[last] = null;
        attachmentPath[last] = null;
        investigationNotes[last] = null;
        feedbackRating[last] = 0;
        feedbackText[last] = null;
        escalationNotified[last] = false;
        tenMinuteReviewNotified[last] = false;
        emergencyCount--;

        saveData();   // also refreshes emergengy.txt
        logNotification("EMERGENCY REMOVED", id, "Resolved emergency removed by " + removedBy
                + ". The ID can be reassigned to a later report.");
        return true;
    }


    static void removeResolvedEmergencyMenu() {
        if (emergencyCount == 0) {
            System.out.println("No emergency records available.");
            return;
        }
        System.out.print("\nEnter Emergency ID to remove: ");
        String id = sc.nextLine().trim();
        int index = findById(id);
        if (index == -1) {
            System.out.println("Emergency ID not found.");
            return;
        }
        if (!canManageEmergency(index)) {
            System.out.println("Your administrator role cannot manage this emergency type.");
            return;
        }
        if (!isResolvedStatus(emergencyStatus[index])) {
            System.out.println("Only RESOLVED emergencies can be removed. Current status: "
                    + emergencyStatus[index]);
            return;
        }

        System.out.println("\nEmergency ID : " + emergencyId[index]);
        System.out.println("Type         : " + emergencyType[index]);
        System.out.println("Location     : " + emergencyLocation[index]);
        System.out.println("Resolved At  : " + (resolvedTime[index] == null || resolvedTime[index].isEmpty()
                ? "Not recorded" : resolvedTime[index]));
        int confirm = readYesNo("Remove this resolved emergency from the list? (1-Yes / 2-No): ");
        if (confirm != 1) {
            System.out.println("Removal cancelled.");
            return;
        }

        String removedId = emergencyId[index];
        if (removeResolvedEmergency(index, loggedInAdminUsername)) {
            System.out.println("Emergency " + removedId + " removed. A copy is kept in " + REMOVED_FILE + ".");
            System.out.println("Its ID can be reassigned to a later report after all 1000 IDs have been used.");
        } else {
            System.out.println("The emergency could not be removed.");
        }
    }


    static int parseIntSafe(String value, int fallback) {
        try { return Integer.parseInt(value); }
        catch (Exception e) { return fallback; }
    }


    static long parseLongSafe(String value, long fallback) {
        try { return Long.parseLong(value); }
        catch (Exception e) { return fallback; }
    }


    // =========================================================
    // QUICK SOS / ONE-CLICK EMERGENCY REPORTING
    // =========================================================

    static void quickSOS() {
        if (emergencyCount >= MAX_REPORTS) {
            System.out.println("Emergency storage is full.");
            return;
        }
        System.out.println("\n========== QUICK SOS ==========");
        System.out.println("Use this only for an urgent real incident.");
        System.out.print("Your name: ");
        String name = sc.nextLine().trim();
        if (name.isEmpty()) name = "Anonymous SOS";
        System.out.print("Student/Staff ID (optional): ");
        String sid = sc.nextLine().trim();
        String type = chooseEmergencyType();
        String location = chooseLocation();

        int i = emergencyCount;
        String id = allocateEmergencyId();
        if (id == null) {
            System.out.println("No free Emergency ID is available. Remove resolved emergencies first.");
            return;
        }
        emergencyId[i] = id;
        reporterName[i] = name;
        studentId[i] = sid;
        emergencyType[i] = type;
        emergencyLocation[i] = location;
        emergencyTime[i] = getCurrentTime();
        reportEpochMillis[i] = System.currentTimeMillis();
        emergencyPriority[i] = "CRITICAL";
        priorityScore[i] = 100;
        emergencyStatus[i] = "REPORTED";
        assignedTeam[i] = getTeam(type);
        acknowledgedTime[i] = "";
        respondingTime[i] = "";
        resolvedTime[i] = "";
        attachmentPath[i] = "";
        investigationNotes[i] = "QUICK SOS REPORT";
        feedbackRating[i] = 0;
        feedbackText[i] = "";
        escalationNotified[i] = false;
        tenMinuteReviewNotified[i] = false;
        emergencyCount++;
        saveData();
        logNotification("QUICK SOS", id, "CRITICAL SOS at " + location + ". Assigned team: " + assignedTeam[i]);
        System.out.println("\nSOS submitted. Emergency ID: " + id);
        System.out.println("Report saved to " + REPORTS_TEXT_FILE);
        System.out.println("Priority: CRITICAL | Team: " + assignedTeam[i]);
        System.out.println("Please also call campus emergency contacts or 112 when needed.");
    }


    // =========================================================
    // QR LOCATION TOKENS (A QR SCANNER CAN TYPE THE TOKEN)
    // =========================================================

    static String resolveLocationQrToken(String token) {
        if (token == null) return null;
        switch (token.trim().toUpperCase()) {
            case "LOC-MAIN": return "MAIN BLOCK";
            case "LOC-CMM": return "CMM BLOCK";
            case "LOC-POLYTECHNIC": return "POLYTECHNIC BLOCK";
            case "LOC-NURSING": return "NURSING BLOCK";
            case "LOC-PHARMACY": return "PHARMACY BLOCK";
            case "LOC-MANAGEMENT": return "MANAGMENT BLOCK";
            case "LOC-PARKING": return "PARKING AREA";
            case "LOC-SKILL-LAB": return "SKILL LAB";
            case "LOC-PLAYGROUND": return "PLAYGROUND";
            case "LOC-CANTEEN": return "CANTEEN";
            case "LOC-LIBRARY": return "LIBRARY";
            case "LOC-BOYS-HOSTEL-1": return "BOY'S HOSTEL 1";
            case "LOC-BOYS-HOSTEL-2": return "BOY'S HOSTEL 2";
            case "LOC-LABORATORY": return "LABORATORY";
            default: return null;
        }
    }


    static void printCampusQrTokens() {
        System.out.println("\n======= CAMPUS QR LOCATION TOKENS =======");
        System.out.println("Create a QR code externally using each token as its text.");
        System.out.println("A keyboard-style QR scanner can enter the token into option 16.");
        String[] tokens = {"LOC-MAIN", "LOC-CMM", "LOC-POLYTECHNIC", "LOC-NURSING",
                "LOC-PHARMACY", "LOC-MANAGEMENT", "LOC-PARKING", "LOC-SKILL-LAB",
                "LOC-PLAYGROUND", "LOC-CANTEEN", "LOC-LIBRARY", "LOC-BOYS-HOSTEL-1",
                "LOC-BOYS-HOSTEL-2", "LOC-LABORATORY"};
        for (String token : tokens) System.out.println(token);
    }


    // =========================================================
    // INCIDENT PHOTO ATTACHMENT
    // =========================================================

    static void attachEmergencyImage(int index, String sourcePath) {
        try {
            Path source = Paths.get(sourcePath);
            if (!Files.exists(source) || !Files.isRegularFile(source)) {
                System.out.println("Image file not found. Attachment skipped.");
                return;
            }
            Files.createDirectories(Paths.get(ATTACHMENT_FOLDER));
            String originalName = source.getFileName().toString().replaceAll("[^A-Za-z0-9._-]", "_");
            Path destination = Paths.get(ATTACHMENT_FOLDER, emergencyId[index] + "_" + originalName);
            Files.copy(source, destination, StandardCopyOption.REPLACE_EXISTING);
            attachmentPath[index] = destination.toString();
            System.out.println("Incident image attached: " + attachmentPath[index]);
        } catch (Exception e) {
            System.out.println("Could not attach image: " + e.getMessage());
        }
    }


    // =========================================================
    // NOTIFICATION CENTRE (LOCAL SIMULATION / AUDIT LOG)
    // =========================================================

    static void viewNotificationCentre() {
        System.out.println("\n========== NOTIFICATION CENTRE ==========");
        File file = new File(NOTIFICATION_FILE);
        if (!file.exists()) {
            System.out.println("No notifications recorded.");
            return;
        }
        try (Scanner reader = new Scanner(file)) {
            int shown = 0;
            while (reader.hasNextLine()) {
                System.out.println(reader.nextLine());
                shown++;
            }
            if (shown == 0) System.out.println("No notifications recorded.");
        } catch (Exception e) {
            System.out.println("Could not read notifications.");
        }
        System.out.println("\nNote: These are local in-app/log notifications. SMS and email require a configured service/provider.");
    }


    // =========================================================
    // ANALYTICS DASHBOARD AND TEXT HEATMAP
    // =========================================================

    static void analyticsDashboard() {
        updateExpiredEmergencies();
        int reported = 0, acknowledged = 0, responding = 0, resolved = 0, pendingReview = 0;
        int critical = 0, high = 0, medium = 0, low = 0;
        long totalResponseMillis = 0;
        int responseSamples = 0;
        for (int i = 0; i < emergencyCount; i++) {
            String st = emergencyStatus[i] == null ? "" : emergencyStatus[i];
            if ("REPORTED".equalsIgnoreCase(st)) reported++;
            else if ("ACKNOWLEDGED".equalsIgnoreCase(st)) acknowledged++;
            else if ("RESPONDING".equalsIgnoreCase(st)) responding++;
            if (isResolvedStatus(st)) resolved++;
            if (tenMinuteReviewNotified[i] && !isResolvedStatus(st)) pendingReview++;
            String pr = emergencyPriority[i] == null ? "" : emergencyPriority[i];
            if ("CRITICAL".equalsIgnoreCase(pr)) critical++;
            else if ("HIGH".equalsIgnoreCase(pr)) high++;
            else if ("MEDIUM".equalsIgnoreCase(pr)) medium++;
            else low++;
            if (reportEpochMillis[i] > 0 && acknowledgedTime[i] != null && !acknowledgedTime[i].isEmpty()) {
                long ack = parseReportTime(acknowledgedTime[i]);
                if (ack > 0 && ack >= reportEpochMillis[i]) {
                    totalResponseMillis += ack - reportEpochMillis[i];
                    responseSamples++;
                }
            }
        }
        System.out.println("\n========== CAMPUS SAFETY DASHBOARD ==========");
        System.out.println("Total reports       : " + emergencyCount + "/" + MAX_REPORTS);
        System.out.println("Reported            : " + reported);
        System.out.println("Acknowledged        : " + acknowledged);
        System.out.println("Responding           : " + responding);
        System.out.println("Resolved             : " + resolved);
        System.out.println("10-minute review due : " + pendingReview);
        System.out.println("CRITICAL             : " + critical);
        System.out.println("HIGH                 : " + high);
        System.out.println("MEDIUM               : " + medium);
        System.out.println("LOW                  : " + low);
        System.out.println("Average acknowledgement time: "
                + (responseSamples == 0 ? "Not available" : formatDuration(totalResponseMillis / responseSamples)));
        System.out.println("\nPriority chart:");
        printBar("CRITICAL", critical);
        printBar("HIGH", high);
        printBar("MEDIUM", medium);
        printBar("LOW", low);
        System.out.println("=============================================");
    }


    static void printBar(String label, int count) {
        System.out.printf("%-10s | ", label);
        int bars = Math.min(count, 50);
        for (int i = 0; i < bars; i++) System.out.print("#");
        System.out.println(" (" + count + ")");
    }


    // =========================================================
    // INVESTIGATION NOTES AND FEEDBACK REVIEW
    // =========================================================

    static void investigationAndFeedback() {
        System.out.print("Enter Emergency ID: ");
        int index = findById(sc.nextLine().trim());
        if (index < 0) {
            System.out.println("Emergency ID not found.");
            return;
        }
        if (!canManageEmergency(index)) {
            System.out.println("Your administrator role cannot access this incident.");
            return;
        }
        System.out.println("1. Add investigation note");
        System.out.println("2. View feedback and notes");
        int choice = readInt("Choose: ");
        if (choice == 1) {
            System.out.print("Enter investigation note: ");
            String note = sc.nextLine().trim();
            if (!note.isEmpty()) {
                String entry = getCurrentTime() + ": " + note;
                investigationNotes[index] = (investigationNotes[index] == null || investigationNotes[index].isEmpty())
                        ? entry : investigationNotes[index] + " ; " + entry;
                saveData();
                logNotification("INVESTIGATION NOTE", emergencyId[index], "An investigation note was added.");
                System.out.println("Investigation note saved.");
            }
        } else if (choice == 2) {
            System.out.println("Notes: " + investigationNotes[index]);
            System.out.println("Feedback rating: " + feedbackRating[index] + "/5");
            System.out.println("Feedback: " + feedbackText[index]);
        } else {
            System.out.println("Invalid choice.");
        }
    }


    static void collectEmergencyFeedback(int index) {
        System.out.println("\n======= EMERGENCY FEEDBACK =======");
        System.out.println("1. Excellent  2. Good  3. Average  4. Poor  5. Very Poor");
        int rating = readInt("Rate the response (1-5, or 0 to skip): ");
        if (rating < 1 || rating > 5) return;
        feedbackRating[index] = rating;
        System.out.print("Comments (optional): ");
        feedbackText[index] = sc.nextLine().trim();
        saveData();
        System.out.println("Thank you. Feedback saved.");
    }


    // =========================================================
    // BACKUP, RESTORE AND CSV EXPORT
    // =========================================================

    static void backupRestoreExportMenu() {
        System.out.println("\n1. Create backup");
        System.out.println("2. Restore latest backup");
        System.out.println("3. Export reports to CSV");
        int choice = readInt("Choose: ");
        if (choice == 1) createDataBackup();
        else if (choice == 2) restoreLatestBackup();
        else if (choice == 3) exportReportsCsv();
        else System.out.println("Invalid choice.");
    }


    static void createDataBackup() {
        try {
            saveData();
            Files.createDirectories(Paths.get(BACKUP_FOLDER));
            String stamp = new SimpleDateFormat("yyyyMMdd_HHmmss").format(new Date());
            Path source = Paths.get(DATA_FILE);
            Path destination = Paths.get(BACKUP_FOLDER, "emergency_data_" + stamp + ".txt");
            if (Files.exists(source)) Files.copy(source, destination, StandardCopyOption.REPLACE_EXISTING);
            System.out.println("Backup created: " + destination);
        } catch (Exception e) {
            System.out.println("Backup failed: " + e.getMessage());
        }
    }


    static void restoreLatestBackup() {
        File folder = new File(BACKUP_FOLDER);
        File[] backups = folder.listFiles((dir, name) -> name.startsWith("emergency_data_") && name.endsWith(".txt"));
        if (backups == null || backups.length == 0) {
            System.out.println("No backup files found.");
            return;
        }
        java.util.Arrays.sort(backups, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        System.out.println("Latest backup: " + backups[0].getName());
        int confirm = readYesNo("Restore this backup? Current data file will be replaced. (1-Yes / 2-No): ");
        if (confirm != 1) return;
        try {
            Files.copy(backups[0].toPath(), Paths.get(DATA_FILE), StandardCopyOption.REPLACE_EXISTING);
            emergencyCount = 0;
            nextId = 1001;
            loadData();
            System.out.println("Backup restored.");
        } catch (Exception e) {
            System.out.println("Restore failed: " + e.getMessage());
        }
    }


    static void exportReportsCsv() {
        String fileName = "emergency_report_export.csv";
        try (FileWriter writer = new FileWriter(fileName)) {
            writer.write("Emergency ID,Reporter,Student ID,Type,Location,Reported At,Priority,Team,Status,Acknowledged At,Responding At,Resolved At,Feedback Rating,Feedback,Attachment\n");
            for (int i = 0; i < emergencyCount; i++) {
                writer.write(csv(emergencyId[i]) + "," + csv(reporterName[i]) + "," + csv(studentId[i]) + ","
                        + csv(emergencyType[i]) + "," + csv(emergencyLocation[i]) + "," + csv(emergencyTime[i]) + ","
                        + csv(emergencyPriority[i]) + "," + csv(assignedTeam[i]) + "," + csv(emergencyStatus[i]) + ","
                        + csv(acknowledgedTime[i]) + "," + csv(respondingTime[i]) + "," + csv(resolvedTime[i]) + ","
                        + feedbackRating[i] + "," + csv(feedbackText[i]) + "," + csv(attachmentPath[i]) + "\n");
            }
            System.out.println("CSV exported: " + fileName);
        } catch (Exception e) {
            System.out.println("CSV export failed: " + e.getMessage());
        }
    }


    static String csv(String value) {
        if (value == null) value = "";
        return "\"" + value.replace("\"", "\"\"") + "\"";
    }


    // =========================================================
    // MONTHLY EMERGENCY REPORT
    // =========================================================

    static void monthlyEmergencyReport() {
        java.util.Map<String, Integer> monthlyCounts = new java.util.TreeMap<>();
        SimpleDateFormat monthFormat = new SimpleDateFormat("yyyy-MM");
        SimpleDateFormat inputFormat = new SimpleDateFormat("dd-MM-yyyy HH:mm:ss");
        for (int i = 0; i < emergencyCount; i++) {
            try {
                Date date = inputFormat.parse(emergencyTime[i]);
                String month = monthFormat.format(date);
                monthlyCounts.put(month, monthlyCounts.getOrDefault(month, 0) + 1);
            } catch (Exception ignored) { }
        }
        System.out.println("\n========== MONTHLY EMERGENCY REPORT ==========");
        if (monthlyCounts.isEmpty()) {
            System.out.println("No dated emergency reports available.");
        } else {
            for (java.util.Map.Entry<String, Integer> entry : monthlyCounts.entrySet()) {
                System.out.println(entry.getKey() + " : " + entry.getValue() + " report(s)");
            }
        }
        System.out.println("Total reports: " + emergencyCount);
        System.out.println("Use option 11 -> Export reports to CSV for a full spreadsheet report.");
    }


    // =========================================================
    // EMERGENCY CONTACT MANAGEMENT
    // =========================================================

    static void manageEmergencyContacts() {
        if (!"SUPER_ADMIN".equals(loggedInAdminRole)) {
            System.out.println("Only the Super Admin can edit emergency contacts.");
            return;
        }
        for (int i = 0; i < contactNames.length; i++) {
            System.out.println((i + 1) + ". " + contactNames[i] + " : " + contactNumbers[i]);
        }
        int choice = readInt("Select contact to update (1-6, 0 to cancel): ");
        if (choice == 0) return;
        if (choice < 1 || choice > contactNames.length) {
            System.out.println("Invalid contact.");
            return;
        }
        int i = choice - 1;
        System.out.print("New contact name: ");
        String newName = sc.nextLine().trim();
        System.out.print("New phone number: ");
        String newNumber = sc.nextLine().trim();
        if (newName.isEmpty() || newNumber.isEmpty()) {
            System.out.println("Name and number cannot be empty.");
            return;
        }
        contactNames[i] = newName;
        contactNumbers[i] = newNumber;
        saveContacts();
        System.out.println("Contact updated.");
    }


    static void saveContacts() {
        try (FileWriter writer = new FileWriter("emergency_contacts.txt")) {
            for (int i = 0; i < contactNames.length; i++) {
                writer.write(cleanText(contactNames[i]) + "|" + cleanText(contactNumbers[i]) + System.lineSeparator());
            }
        } catch (Exception e) {
            System.out.println("Could not save contacts.");
        }
    }


    static void loadContacts() {
        File file = new File("emergency_contacts.txt");
        if (!file.exists()) return;
        try (Scanner reader = new Scanner(file)) {
            int i = 0;
            while (reader.hasNextLine() && i < contactNames.length) {
                String[] row = reader.nextLine().split("\\|", -1);
                if (row.length >= 2) {
                    contactNames[i] = row[0];
                    contactNumbers[i] = row[1];
                    i++;
                }
            }
        } catch (Exception e) {
            System.out.println("Could not load contacts; using demo defaults.");
        }
    }


    // =========================================================
    // CLEAN TEXT BEFORE SAVING
    // =========================================================

    static String cleanText(
            String text) {


        if (text == null) {

            return "";
        }


        /*
         * | is used as the separator in the file.
         * Replace it if the user enters it.
         */

        return text.replace("|", "/")
                .replace("\r", " ")
                .replace("\n", " ");
    }


    // =========================================================
    // BASIC INTEGER INPUT
    // =========================================================

    static int readInt(
            String message) {


        while (true) {


            System.out.print(
                    message);


            if (sc.hasNextInt()) {


                int number =
                        sc.nextInt();


                sc.nextLine();


                return number;


            } else {


                System.out.println(
                        "Please enter a number.");


                sc.nextLine();
            }
        }
    }


    // =========================================================
    // YES / NO INPUT
    // =========================================================

    static int readYesNo(
            String message) {


        while (true) {


            int answer =
                    readInt(message);


            if (answer == 1
                    || answer == 2) {


                return answer;
            }


            System.out.println(
                    "Please enter 1 for Yes "
                    + "or 2 for No.");
        }
    }


    // =========================================================
    // CURRENT DATE AND TIME
    // =========================================================

    static String getCurrentTime() {


        SimpleDateFormat format =
                new SimpleDateFormat(
                        "dd-MM-yyyy HH:mm:ss");


        Date date =
                new Date();


        return format.format(date);
    }


    // =========================================================
    // SIMPLE TEXT PADDING
    // =========================================================

    static String padRight(
            String text,
            int length) {


        while (text.length() < length) {

            text = text + " ";
        }


        return text;
    }


    // =========================================================
    // WEBSITE (HTML + CSS) AND PDF DOWNLOAD - built into this same file
    // Start it from the main menu (option 8) or run:
    //     java SmartCampusEmergencyAssistant2   (website starts automatically) // CHANGED (comment only)
    // Then open  http://localhost:8080  in a browser.
    // The website uses the same arrays, scoring, teams, admin accounts and
    // data files as the console program, so both always stay in sync.
    // =========================================================

    static final int WEB_PORT = 8080;
    static final String PDF_FOLDER = "reports_pdf";
    static final long SESSION_MILLIS = 60L * 60L * 1000L;
    static HttpServer webServer;
    static boolean browserOpened = false; // CHANGED: open the browser only once per run
    static final Map<String, String[]> webSessions = new ConcurrentHashMap<>();
    static final Map<String, long[]> webLoginFailures = new ConcurrentHashMap<>();

    static final String[] WEB_TYPES = {"Medical Emergency", "Fire", "Accident", "Security Threat",
            "Missing Person", "Electrical Problem", "Other"};
    static final String[] WEB_LOCATIONS = {"MAIN BLOCK", "CMM BLOCK", "POLYTECHNIC BLOCK", "NURSING BLOCK",
            "PHARMACY BLOCK", "MANAGMENT BLOCK", "PARKING AREA", "SKILL LAB", "PLAYGROUND", "CANTEEN",
            "LIBRARY", "BOY'S HOSTEL 1", "BOY'S HOSTEL 2", "LABORATORY"};
    static final String[] WEB_TEAMS = {"Campus Medical Team", "Security / Fire Response Team",
            "Campus Security Team", "Security / Student Affairs Team", "Electrical Maintenance Team",
            "Campus Administration Team"};
    static final String[] WEB_STATUSES = {"REPORTED", "ACKNOWLEDGED", "RESPONDING", "RESOLVED"};
    static final String[] WEB_ROLES = {"SECURITY_ADMIN", "MEDICAL_ADMIN", "MAINTENANCE_ADMIN", "SUPER_ADMIN"};

    static final String WEB_CSS =
            ":root{--red:#c62828;--dark:#1b1f2a;--bg:#f4f6fa;--card:#fff;--line:#e2e6ee;--text:#1d2433;--muted:#5d6678}\n" +
            "*{box-sizing:border-box}\n" +
            "body{margin:0;font-family:system-ui,-apple-system,Segoe UI,Roboto,Arial,sans-serif;background:var(--bg);color:var(--text);line-height:1.5}\n" +
            "header{background:var(--dark);color:#fff}\n" +
            ".bar{max-width:1100px;margin:auto;padding:14px 18px;display:flex;flex-wrap:wrap;align-items:center;justify-content:space-between;gap:10px}\n" +
            ".brand{font-weight:700;font-size:1.05rem}\n" +
            ".brand span{color:#ff6b6b}\n" +
            "nav a{color:#d8dde8;text-decoration:none;margin-left:16px;font-size:.95rem}\n" +
            "nav a:hover{color:#fff}\n" +
            "main{max-width:1100px;margin:22px auto;padding:0 18px}\n" +
            ".hero{background:linear-gradient(135deg,#b71c1c,#e53935);color:#fff;border-radius:14px;padding:34px 26px;margin-bottom:20px}\n" +
            ".hero h1{margin:0 0 8px;font-size:1.8rem}\n" +
            ".hero p{margin:0 0 18px;opacity:.95}\n" +
            ".btn{display:inline-block;background:var(--red);color:#fff;border:0;border-radius:8px;padding:10px 18px;font-size:1rem;cursor:pointer;text-decoration:none;margin:2px 2px 2px 0}\n" +
            ".btn:hover{filter:brightness(1.1)}\n" +
            ".btn.light{background:#fff;color:var(--red);font-weight:600}\n" +
            ".btn.gray{background:#4b5568}\n" +
            ".btn.small{padding:6px 12px;font-size:.88rem}\n" +
            ".grid{display:grid;grid-template-columns:repeat(auto-fit,minmax(200px,1fr));gap:14px;margin-bottom:16px}\n" +
            ".card{background:var(--card);border:1px solid var(--line);border-radius:12px;padding:18px;margin-bottom:16px;box-shadow:0 1px 3px rgba(0,0,0,.05)}\n" +
            ".grid .card{margin-bottom:0}\n" +
            ".card h2,.card h3{margin-top:0}\n" +
            ".stat{text-align:center;color:var(--muted)}\n" +
            ".stat b{display:block;font-size:2rem;color:var(--text)}\n" +
            "label{display:block;font-weight:600;margin:12px 0 4px}\n" +
            "input,select{width:100%;padding:10px;border:1px solid #c9d0dc;border-radius:8px;font-size:1rem;font-family:inherit;background:#fff;color:var(--text)}\n" +
            ".checks label{font-weight:400;display:flex;gap:8px;align-items:center;margin:8px 0}\n" +
            ".checks input{width:auto}\n" +
            ".row{display:grid;grid-template-columns:1fr 1fr;gap:12px}\n" +
            "@media(max-width:600px){.row{grid-template-columns:1fr}nav a{margin:0 12px 0 0}}\n" +
            "table{width:100%;border-collapse:collapse;font-size:.92rem}\n" +
            "th,td{padding:9px 8px;border-bottom:1px solid var(--line);text-align:left;vertical-align:top}\n" +
            "th{background:#eef1f7;white-space:nowrap}\n" +
            ".scroll{overflow-x:auto}\n" +
            ".badge{display:inline-block;padding:2px 9px;border-radius:99px;font-size:.8rem;font-weight:700;color:#fff;white-space:nowrap}\n" +
            ".CRITICAL{background:#b71c1c}\n" +
            ".HIGH{background:#ef6c00}\n" +
            ".MEDIUM{background:#f9a825;color:#222}\n" +
            ".LOW{background:#2e7d32}\n" +
            ".msg{padding:12px 14px;border-radius:8px;margin-bottom:14px}\n" +
            ".ok{background:#e6f4ea;border:1px solid #b7dfc2}\n" +
            ".err{background:#fdecea;border:1px solid #f3b9b3}\n" +
            ".warn{background:#fff4e0;border:1px solid #f1d49b}\n" +
            ".inline{display:flex;gap:6px;flex-wrap:wrap;align-items:center;margin-bottom:6px}\n" +
            ".inline select{width:auto;padding:6px;font-size:.9rem}\n" +
            ".muted{color:var(--muted)}\n" +
            "footer{text-align:center;color:var(--muted);padding:22px;font-size:.88rem}\n" +
            "";


    static void startWebsite() {
        if (webServer != null) {
            // CHANGED: no "already running" failure; just make sure the browser is shown.
            openBrowser("http://localhost:" + WEB_PORT);
            return;
        }
        try {
            webServer = HttpServer.create(new InetSocketAddress(WEB_PORT), 0);
            webServer.createContext("/", exchange -> {
                try {
                    // Same lock as saveData(), so web and console threads never clash.
                    synchronized (SmartCampusEmergencyAssistant2.class) { // CHANGED
                        webRoute(exchange);
                    }
                } catch (Exception e) {
                    try {
                        webHtml(exchange, 500, "Error", "<div class='card'><h2>Something went wrong</h2>"
                                + "<p>Please go back and try again.</p></div>");
                    } catch (Exception ignored) { }
                } finally {
                    exchange.close();
                }
            });
            webServer.setExecutor(Executors.newFixedThreadPool(8, r -> {
                Thread thread = new Thread(r, "Web-Worker");
                thread.setDaemon(true);
                return thread;
            }));
            webServer.start();

            System.out.println("\n===============================================");
            System.out.println("   WEBSITE STARTED");
            System.out.println("===============================================");
            System.out.println("Open in this computer : http://localhost:" + WEB_PORT);
            try {
                System.out.println("Open from other devices on the same Wi-Fi : http://"
                        + InetAddress.getLocalHost().getHostAddress() + ":" + WEB_PORT);
            } catch (Exception ignored) { }
            System.out.println("Reports are saved in " + DATA_FILE + " and " + REPORTS_TEXT_FILE);
            System.out.println("PDF copies are saved in the folder: " + PDF_FOLDER);
            System.out.println("The console menu keeps working while the website runs.");

            // CHANGED: open the website automatically, only once per program run.
            if (!browserOpened) {
                browserOpened = true;
                openBrowser("http://localhost:" + WEB_PORT);
            }
        } catch (Exception e) {
            webServer = null;
            System.out.println("Could not start the website (is port " + WEB_PORT
                    + " already in use?): " + e.getMessage());
        }
    }


    // CHANGED: new method - opens the given URL in the default browser.
    static void openBrowser(String url) {
        try {
            if (Desktop.isDesktopSupported()
                    && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                Desktop.getDesktop().browse(new URI(url));
                return;
            }
        } catch (Throwable ignored) {
            // fall through to the operating-system fallback below
        }
        try {
            String os = System.getProperty("os.name", "").toLowerCase();
            if (os.contains("win")) {
                new ProcessBuilder("rundll32", "url.dll,FileProtocolHandler", url).start();
            } else if (os.contains("mac")) {
                new ProcessBuilder("open", url).start();
            } else {
                new ProcessBuilder("xdg-open", url).start();
            }
        } catch (Throwable e) {
            System.out.println("Could not open the browser automatically. Open this link manually: http://localhost:8080");
        }
    }


    static void stopWebsite() {
        if (webServer != null) {
            webServer.stop(0);
            webServer = null;
            System.out.println("Website stopped.");
        }
    }


    // ---------- request routing ----------

    static void webRoute(HttpExchange ex) throws Exception {
        String path = ex.getRequestURI().getPath();
        boolean post = "POST".equalsIgnoreCase(ex.getRequestMethod());

        switch (path) {
            case "/style.css":
                webSend(ex, 200, "text/css; charset=utf-8", WEB_CSS.getBytes(StandardCharsets.UTF_8));
                break;
            case "/favicon.ico":
                webSend(ex, 204, "image/x-icon", new byte[0]);
                break;
            case "/":
                webHome(ex);
                break;
            case "/report":
                if (post) webSubmitReport(ex); else webHtml(ex, 200, "Report Emergency", webReportFormHtml(""));
                break;
            case "/track":
                webTrack(ex);
                break;
            case "/report.pdf":
                webSingleReportPdf(ex);
                break;
            case "/setup":
                webSetup(ex, post);
                break;
            case "/login":
                webLogin(ex, post);
                break;
            case "/logout":
                webLogout(ex);
                break;
            case "/admin":
                webAdmin(ex);
                break;
            case "/admin/status":
                if (post) webUpdateStatus(ex); else webRedirect(ex, "/admin");
                break;
            case "/admin/team":
                if (post) webUpdateTeam(ex); else webRedirect(ex, "/admin");
                break;
            case "/admin/newadmin":
                if (post) webNewAdmin(ex); else webRedirect(ex, "/admin");
                break;
            case "/admin/remove":
                if (post) webRemove(ex); else webRedirect(ex, "/admin");
                break;
            case "/reports.pdf":
                webAllReportsPdf(ex);
                break;
            case "/reports.txt":
                webReportsTxt(ex);
                break;
            default:
                webHtml(ex, 404, "Not Found", "<div class='card'><h2>Page not found</h2>"
                        + "<p><a href='/'>Go to the home page</a></p></div>");
        }
    }


    // ---------- small helpers ----------

    static String webEsc(String s) {
        if (s == null) return "";
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '&': b.append("&amp;"); break;
                case '<': b.append("&lt;"); break;
                case '>': b.append("&gt;"); break;
                case '"': b.append("&quot;"); break;
                case '\'': b.append("&#39;"); break;
                default: b.append(c);
            }
        }
        return b.toString();
    }


    static void webSend(HttpExchange ex, int code, String type, byte[] body) throws IOException {
        ex.getResponseHeaders().set("Content-Type", type);
        ex.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
        ex.getResponseHeaders().set("Cache-Control", "no-store");
        ex.sendResponseHeaders(code, body.length == 0 ? -1 : body.length);
        if (body.length > 0) {
            try (OutputStream os = ex.getResponseBody()) {
                os.write(body);
            }
        }
    }


    static void webHtml(HttpExchange ex, int code, String title, String body) throws IOException {
        String html = webPage(title, body, webSession(ex));
        webSend(ex, code, "text/html; charset=utf-8", html.getBytes(StandardCharsets.UTF_8));
    }


    static void webRedirect(HttpExchange ex, String location) throws IOException {
        ex.getResponseHeaders().set("Location", location);
        ex.sendResponseHeaders(303, -1);
    }


    static String webPage(String title, String body, String[] session) {
        StringBuilder h = new StringBuilder();
        h.append("<!DOCTYPE html><html lang='en'><head><meta charset='UTF-8'>");
        h.append("<meta name='viewport' content='width=device-width, initial-scale=1'>");
        h.append("<title>").append(webEsc(title)).append(" - Smart Campus Emergency</title>");
        h.append("<link rel='stylesheet' href='/style.css'></head><body>");
        h.append("<header><div class='bar'><div class='brand'>&#128680; EWIT <span>Smart Campus</span> Emergency Assistant</div><nav>");
        h.append("<a href='/'>Home</a><a href='/report'>Report Emergency</a><a href='/track'>Track</a>");
        if (session != null) {
            h.append("<a href='/admin'>Dashboard</a><a href='/logout'>Logout (")
                    .append(webEsc(session[0])).append(")</a>");
        } else {
            h.append("<a href='/login'>Admin Login</a>");
        }
        h.append("</nav></div></header><main>").append(body).append("</main>");
        h.append("<footer>East West Institute of Technology &middot; Smart Campus Emergency Assistant<br>");
        h.append("For a life-threatening emergency call 112 immediately.</footer></body></html>");
        return h.toString();
    }


    static Map<String, String> webParse(String raw) {
        Map<String, String> m = new HashMap<>();
        if (raw == null || raw.isEmpty()) return m;
        for (String pair : raw.split("&")) {
            int eq = pair.indexOf('=');
            try {
                String k = URLDecoder.decode(eq < 0 ? pair : pair.substring(0, eq), "UTF-8");
                String v = eq < 0 ? "" : URLDecoder.decode(pair.substring(eq + 1), "UTF-8");
                m.put(k, v);
            } catch (Exception ignored) { }
        }
        return m;
    }


    static Map<String, String> webQuery(HttpExchange ex) {
        return webParse(ex.getRequestURI().getRawQuery());
    }


    static Map<String, String> webForm(HttpExchange ex) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        byte[] chunk = new byte[2048];
        int n;
        int total = 0;
        try (InputStream in = ex.getRequestBody()) {
            while (total < 50000 && (n = in.read(chunk)) > 0) {
                buf.write(chunk, 0, n);
                total += n;
            }
        }
        return webParse(new String(buf.toByteArray(), StandardCharsets.UTF_8));
    }


    static int webIndexOf(String[] values, String value) {
        for (int i = 0; i < values.length; i++) {
            if (values[i].equals(value)) return i;
        }
        return -1;
    }


    static String webLimit(String text, int max) {
        String t = text == null ? "" : text.trim();
        return t.length() > max ? t.substring(0, max) : t;
    }


    static String webBadge(String priority) {
        String p = priority == null ? "LOW" : priority.toUpperCase();
        if (!p.equals("CRITICAL") && !p.equals("HIGH") && !p.equals("MEDIUM")) p = "LOW";
        return "<span class='badge " + p + "'>" + p + "</span>";
    }


    // Reloads the page every 20 s so automatic status changes appear (skipped while a field is in use).
    static String webAutoRefreshScript() {
        return "<script>setInterval(function(){var a=document.activeElement;"
                + "if(!a||a===document.body){location.reload();}},20000);</script>";
    }


    static String webMessage(String code) {
        switch (code == null ? "" : code) {
            case "status": return "Status updated and saved successfully.";
            case "team": return "Assigned team updated and saved successfully.";
            case "admin": return "Admin account created successfully.";
            case "denied": return "Your administrator role is not allowed to do that.";
            case "removed": return "Resolved emergency removed. A copy is kept in " + REMOVED_FILE
                    + ", and its ID can be reassigned to a later report once all 1000 IDs have been used.";
            case "notresolved": return "Only resolved emergencies can be removed.";
            case "bad": return "Invalid request. Nothing was changed.";
            default: return "";
        }
    }


    // ---------- sessions and admin accounts ----------

    static String[] webSession(HttpExchange ex) {
        String cookie = ex.getRequestHeaders().getFirst("Cookie");
        if (cookie == null) return null;
        for (String part : cookie.split(";")) {
            part = part.trim();
            if (part.startsWith("SID=")) {
                String token = part.substring(4);
                String[] s = webSessions.get(token);
                if (s != null && Long.parseLong(s[2]) > System.currentTimeMillis()) return s;
                webSessions.remove(token);
            }
        }
        return null;
    }


    static boolean webAdminExists() {
        File f = new File(ADMIN_FILE);
        return f.exists() && f.length() > 0;
    }


    // Returns an error message, or null when the account was created.
    static String webCreateAdmin(String username, String role, String password, String confirm) {
        if (username.isEmpty()) return "Username cannot be empty.";
        if (username.length() > 30) return "Username is too long (maximum 30 characters).";
        if (username.contains("|") || username.contains(" ")) return "Username cannot contain spaces or '|'.";
        if (findAdminAccount(username) != null) return "That username already exists.";
        if (password.length() < 8) return "Password must contain at least 8 characters.";
        if (!password.equals(confirm)) return "Passwords do not match.";

        byte[] saltBytes = new byte[16];
        new SecureRandom().nextBytes(saltBytes);
        String salt = Base64.getEncoder().encodeToString(saltBytes);
        String hash = hashPassword(password, salt);
        if (hash.isEmpty()) return "Error while securing the password.";

        try (FileWriter writer = new FileWriter(ADMIN_FILE, true)) {
            writer.write(cleanText(username) + "|" + role + "|" + salt + "|" + hash + System.lineSeparator());
        } catch (Exception e) {
            return "Error while saving the admin account.";
        }
        return null;
    }


    static String webAuthForm(String heading, String action, String button, String error, boolean confirm) {
        StringBuilder b = new StringBuilder();
        b.append("<div class='card' style='max-width:460px;margin:auto'><h2>").append(heading).append("</h2>");
        if (error != null && !error.isEmpty()) b.append("<div class='msg err'>").append(webEsc(error)).append("</div>");
        b.append("<form method='post' action='").append(action).append("'>");
        b.append("<label for='username'>Username</label><input id='username' name='username' maxlength='30' required>");
        b.append("<label for='password'>Password").append(confirm ? " (min 8 characters)" : "")
                .append("</label><input id='password' name='password' type='password' required>");
        if (confirm) {
            b.append("<label for='confirm'>Confirm password</label><input id='confirm' name='confirm' type='password' required>");
        }
        b.append("<p><button class='btn' type='submit'>").append(button).append("</button></p></form></div>");
        return b.toString();
    }


    static void webSetup(HttpExchange ex, boolean post) throws Exception {
        if (webAdminExists()) {
            webRedirect(ex, "/login");
            return;
        }
        String intro = "Create the first Super Admin account";
        if (!post) {
            webHtml(ex, 200, "Setup", webAuthForm(intro, "/setup", "Create account", "", true));
            return;
        }
        Map<String, String> f = webForm(ex);
        String error = webCreateAdmin(f.getOrDefault("username", "").trim(), "SUPER_ADMIN",
                f.getOrDefault("password", ""), f.getOrDefault("confirm", ""));
        if (error != null) {
            webHtml(ex, 400, "Setup", webAuthForm(intro, "/setup", "Create account", error, true));
        } else {
            webRedirect(ex, "/login");
        }
    }


    static void webLogin(HttpExchange ex, boolean post) throws Exception {
        if (!webAdminExists()) {
            webRedirect(ex, "/setup");
            return;
        }
        String heading = "Emergency Administrator Login";
        if (!post) {
            webHtml(ex, 200, "Admin Login", webAuthForm(heading, "/login", "Login", "", false));
            return;
        }

        Map<String, String> f = webForm(ex);
        String ip = ex.getRemoteAddress().getAddress().getHostAddress();
        long now = System.currentTimeMillis();
        long[] fail = webLoginFailures.get(ip);
        if (fail != null && fail[0] >= 5 && now - fail[1] < 5L * 60L * 1000L) {
            webHtml(ex, 429, "Admin Login", webAuthForm(heading, "/login", "Login",
                    "Too many failed attempts. Please wait 5 minutes and try again.", false));
            return;
        }

        String username = f.getOrDefault("username", "").trim();
        String password = f.getOrDefault("password", "");
        String[] account = findAdminAccount(username);
        boolean valid = account != null && hashPassword(password, account[2]).equals(account[3]);

        if (!valid) {
            long count = (fail == null || now - fail[1] >= 5L * 60L * 1000L) ? 1 : fail[0] + 1;
            webLoginFailures.put(ip, new long[]{count, now});
            webHtml(ex, 401, "Admin Login", webAuthForm(heading, "/login", "Login",
                    "Invalid username or password.", false));
            return;
        }

        webLoginFailures.remove(ip);
        byte[] tokenBytes = new byte[24];
        new SecureRandom().nextBytes(tokenBytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(tokenBytes);
        webSessions.put(token, new String[]{account[0], account[1], String.valueOf(now + SESSION_MILLIS)});
        ex.getResponseHeaders().add("Set-Cookie", "SID=" + token + "; Path=/; HttpOnly; SameSite=Strict");
        webRedirect(ex, "/admin");
    }


    static void webLogout(HttpExchange ex) throws IOException {
        String cookie = ex.getRequestHeaders().getFirst("Cookie");
        if (cookie != null) {
            for (String part : cookie.split(";")) {
                part = part.trim();
                if (part.startsWith("SID=")) webSessions.remove(part.substring(4));
            }
        }
        ex.getResponseHeaders().add("Set-Cookie", "SID=; Path=/; Max-Age=0; HttpOnly; SameSite=Strict");
        webRedirect(ex, "/");
    }


    // ---------- public pages ----------

    static void webHome(HttpExchange ex) throws IOException {
        int active = 0;
        int resolved = 0;
        for (int i = 0; i < emergencyCount; i++) {
            if (isResolvedStatus(emergencyStatus[i])) resolved++; else active++;
        }
        StringBuilder b = new StringBuilder();
        b.append("<div class='hero'><h1>Report. Track. Stay safe.</h1>");
        b.append("<p>Report a campus emergency in under a minute. The system scores the priority and assigns the right response team automatically.</p>");
        b.append("<a class='btn light' href='/report'>Report an Emergency</a> ");
        b.append("<a class='btn light' href='/track'>Track My Emergency</a></div>");
        b.append("<div class='grid'>");
        b.append("<div class='card stat'><b>").append(emergencyCount).append("</b>Total reports</div>");
        b.append("<div class='card stat'><b>").append(active).append("</b>Active emergencies</div>");
        b.append("<div class='card stat'><b>").append(resolved).append("</b>Resolved</div></div>");

        b.append("<div class='card'><h2>Emergency Contacts</h2><div class='scroll'><table>");
        for (int i = 0; i < contactNames.length; i++) {
            b.append("<tr><td>").append(webEsc(contactNames[i])).append("</td><td><b>")
                    .append(webEsc(contactNumbers[i])).append("</b></td></tr>");
        }
        b.append("</table></div></div>");

        b.append("<div class='card'><h2>Quick Safety Tips</h2><ul>");
        b.append("<li><b>Medical:</b> keep the person safe, contact the campus medical team, give the exact location.</li>");
        b.append("<li><b>Fire:</b> move away, alert others, use emergency exits, never use elevators.</li>");
        b.append("<li><b>Security threat:</b> move to a safe place, avoid confrontation, contact campus security.</li>");
        b.append("<li><b>Electrical:</b> stay away from exposed wires and keep others away.</li></ul></div>");
        webHtml(ex, 200, "Home", b.toString());
    }


    static String webReportFormHtml(String error) {
        StringBuilder b = new StringBuilder();
        b.append("<div class='card'><h2>Report an Emergency</h2>");
        if (error != null && !error.isEmpty()) {
            b.append("<div class='msg err'>").append(webEsc(error)).append("</div>");
        }
        b.append("<div class='msg warn'>Life-threatening emergency? Call <b>112</b> or Campus Security <b>")
                .append(webEsc(contactNumbers[0])).append("</b> first.</div>");
        b.append("<form method='post' action='/report'>");
        b.append("<div class='row'><div><label for='name'>Your name *</label>");
        b.append("<input id='name' name='name' maxlength='60' required></div>");
        b.append("<div><label for='studentId'>Student / staff ID (optional)</label>");
        b.append("<input id='studentId' name='studentId' maxlength='30'></div></div>");

        b.append("<label for='type'>Emergency type *</label><select id='type' name='type'>");
        for (String t : WEB_TYPES) b.append("<option>").append(webEsc(t)).append("</option>");
        b.append("</select>");

        b.append("<label for='location'>Location *</label><select id='location' name='location'>");
        for (String l : WEB_LOCATIONS) b.append("<option>").append(webEsc(l)).append("</option>");
        b.append("<option value='OTHER'>OTHER (type it below)</option></select>");
        b.append("<label for='otherLocation'>Other location (only if OTHER is selected)</label>");
        b.append("<input id='otherLocation' name='otherLocation' maxlength='100'>");

        b.append("<div class='row'><div><label for='floor'>Floor (0 if not applicable)</label>");
        b.append("<input id='floor' name='floor' type='number' min='0' max='50' value='0'></div>");
        b.append("<div><label for='room'>Room (0 if not applicable)</label>");
        b.append("<input id='room' name='room' type='number' min='0' max='9999' value='0'></div></div>");

        b.append("<label>Quick questions (tick what applies)</label><div class='checks'>");
        b.append("<label><input type='checkbox' name='seriousInjury' value='1'> Someone is seriously injured (medical / accident)</label>");
        b.append("<label><input type='checkbox' name='fireSpreading' value='1'> The fire is spreading (fire)</label>");
        b.append("<label><input type='checkbox' name='immediateDanger' value='1'> There is immediate danger to people</label>");
        b.append("<label><input type='checkbox' name='multiplePeople' value='1'> Multiple people are involved</label>");
        b.append("<label><input type='checkbox' name='crowdedLocation' value='1'> This is a crowded location</label>");
        b.append("</div><p><button class='btn' type='submit'>Submit Emergency Report</button></p></form></div>");
        return b.toString();
    }


    static void webSubmitReport(HttpExchange ex) throws Exception {
        Map<String, String> f = webForm(ex);

        if (emergencyCount >= MAX_REPORTS) {
            webHtml(ex, 503, "Report Emergency", webReportFormHtml("Emergency storage is full."));
            return;
        }

        String name = webLimit(f.get("name"), 60);
        String enteredStudentId = webLimit(f.get("studentId"), 30);
        String type = f.getOrDefault("type", "");
        String building = f.getOrDefault("location", "");

        if (name.isEmpty()) {
            webHtml(ex, 400, "Report Emergency", webReportFormHtml("Name cannot be empty."));
            return;
        }
        if (webIndexOf(WEB_TYPES, type) < 0) {
            webHtml(ex, 400, "Report Emergency", webReportFormHtml("Please select a valid emergency type."));
            return;
        }

        // Location (same format as the console: building - Floor n - Room n)
        String location;
        if ("OTHER".equals(building)) {
            location = webLimit(f.get("otherLocation"), 100);
            if (location.isEmpty()) {
                webHtml(ex, 400, "Report Emergency", webReportFormHtml("Location cannot be empty."));
                return;
            }
        } else if (webIndexOf(WEB_LOCATIONS, building) >= 0) {
            int floor = Math.max(0, Math.min(50, parseIntSafe(f.getOrDefault("floor", "0").trim(), 0)));
            int room = Math.max(0, Math.min(9999, parseIntSafe(f.getOrDefault("room", "0").trim(), 0)));
            if (floor == 0 && room == 0) location = building;
            else if (room == 0) location = building + " - Floor " + floor;
            else location = building + " - Floor " + floor + " - Room " + room;
        } else {
            webHtml(ex, 400, "Report Emergency", webReportFormHtml("Please select a valid location."));
            return;
        }

        // Answers (1 = yes, 2 = no) exactly like the console questions
        int seriousInjury = 2;
        int fireSpreading = 2;
        if ((type.equals("Medical Emergency") || type.equals("Accident")) && f.containsKey("seriousInjury")) seriousInjury = 1;
        if (type.equals("Fire") && f.containsKey("fireSpreading")) fireSpreading = 1;
        int immediateDanger = f.containsKey("immediateDanger") ? 1 : 2;
        int multiplePeople = f.containsKey("multiplePeople") ? 1 : 2;
        int crowdedLocation = f.containsKey("crowdedLocation") ? 1 : 2;

        int score = calculatePriorityScore(type, seriousInjury, fireSpreading,
                immediateDanger, multiplePeople, crowdedLocation);
        String priority = classifyPriority(seriousInjury, fireSpreading, immediateDanger, score);
        String id = allocateEmergencyId();
        if (id == null) {
            webHtml(ex, 503, "Report Emergency", webReportFormHtml(
                    "No free Emergency ID is available. An admin must remove resolved emergencies first."));
            return;
        }
        String time = getCurrentTime();
        String team = getTeam(type);
        int duplicateIndex = findDuplicate(type, location);
        String duplicateId = duplicateIndex == -1 ? null : emergencyId[duplicateIndex];

        int i = emergencyCount;
        emergencyId[i] = id;
        reporterName[i] = name;
        emergencyType[i] = type;
        emergencyLocation[i] = location;
        emergencyTime[i] = time;
        emergencyPriority[i] = priority;
        emergencyStatus[i] = "REPORTED";
        assignedTeam[i] = team;
        priorityScore[i] = score;
        reportEpochMillis[i] = System.currentTimeMillis();
        studentId[i] = enteredStudentId;
        acknowledgedTime[i] = "";
        respondingTime[i] = "";
        resolvedTime[i] = "";
        attachmentPath[i] = "";
        investigationNotes[i] = "";
        feedbackRating[i] = 0;
        feedbackText[i] = "";
        escalationNotified[i] = false;
        tenMinuteReviewNotified[i] = false;
        emergencyCount++;

        saveData();   // also refreshes emergengy.txt
        logNotification("NEW EMERGENCY", id, "New " + type + " report at " + location
                + " (website). Priority: " + priority + ". Assigned: " + team);

        StringBuilder b = new StringBuilder();
        b.append("<div class='card'><div class='msg ok'><b>Emergency reported successfully.</b> ");
        b.append("Please remember your Emergency ID.</div>");
        if (duplicateId != null) {
            b.append("<div class='msg warn'>A similar active emergency (").append(webEsc(duplicateId))
                    .append(") already exists at this location. Your report was still recorded.</div>");
        }
        b.append("<h2>").append(webEsc(id)).append("</h2><div class='scroll'><table>");
        b.append("<tr><th>Reported by</th><td>").append(webEsc(name)).append("</td></tr>");
        b.append("<tr><th>Type</th><td>").append(webEsc(type)).append("</td></tr>");
        b.append("<tr><th>Location</th><td>").append(webEsc(location)).append("</td></tr>");
        b.append("<tr><th>Time</th><td>").append(webEsc(time)).append("</td></tr>");
        b.append("<tr><th>Priority</th><td>").append(webBadge(priority)).append(" (score ").append(score).append(")</td></tr>");
        b.append("<tr><th>Assigned team</th><td>").append(webEsc(team)).append("</td></tr>");
        b.append("<tr><th>Status</th><td>REPORTED</td></tr>");
        b.append("<tr><th>Recommended action</th><td>").append(webEsc(getRecommendedAction(priority))).append("</td></tr>");
        b.append("</table></div><p>");
        b.append("<a class='btn' href='/track?id=").append(id).append("'>Track this emergency</a> ");
        b.append("<a class='btn gray' href='/report.pdf?id=").append(id).append("'>Download PDF</a> ");
        b.append("<a class='btn gray' href='/report'>Report another</a></p></div>");
        webHtml(ex, 200, "Report Submitted", b.toString());
    }


    static void webTrack(HttpExchange ex) throws IOException {
        String id = webQuery(ex).getOrDefault("id", "").trim();
        StringBuilder b = new StringBuilder();
        b.append("<div class='card'><h2>Track My Emergency</h2><form method='get' action='/track'>");
        b.append("<label for='id'>Emergency ID (example EMG1001)</label>");
        b.append("<input id='id' name='id' maxlength='20' value='").append(webEsc(id)).append("' required>");
        b.append("<p><button class='btn' type='submit'>Track</button></p></form></div>");

        if (!id.isEmpty()) {
            int i = findById(id);
            if (i < 0) {
                b.append("<div class='msg err'>Emergency ID not found.</div>");
            } else {
                b.append("<div class='card'><h2>").append(webEsc(emergencyId[i])).append("</h2><div class='scroll'><table>");
                b.append("<tr><th>Type</th><td>").append(webEsc(emergencyType[i])).append("</td></tr>");
                b.append("<tr><th>Location</th><td>").append(webEsc(emergencyLocation[i])).append("</td></tr>");
                b.append("<tr><th>Reported at</th><td>").append(webEsc(emergencyTime[i])).append("</td></tr>");
                b.append("<tr><th>Priority</th><td>").append(webBadge(emergencyPriority[i])).append("</td></tr>");
                b.append("<tr><th>Assigned team</th><td>").append(webEsc(assignedTeam[i])).append("</td></tr>");
                b.append("<tr><th>Status</th><td><b>").append(webEsc(emergencyStatus[i])).append("</b></td></tr>");
                String nextUpdate = nextAutoUpdateText(i);
                if (!nextUpdate.isEmpty()) {
                    b.append("<tr><th>Next automatic update</th><td>").append(webEsc(nextUpdate)).append("</td></tr>");
                }
                if (acknowledgedTime[i] != null && !acknowledgedTime[i].isEmpty()) {
                    b.append("<tr><th>Acknowledged</th><td>").append(webEsc(acknowledgedTime[i])).append("</td></tr>");
                }
                if (respondingTime[i] != null && !respondingTime[i].isEmpty()) {
                    b.append("<tr><th>Team responded</th><td>").append(webEsc(respondingTime[i])).append("</td></tr>");
                }
                if (resolvedTime[i] != null && !resolvedTime[i].isEmpty()) {
                    b.append("<tr><th>Resolved at</th><td>").append(webEsc(resolvedTime[i])).append("</td></tr>");
                }
                b.append("</table></div><p><a class='btn gray' href='/report.pdf?id=").append(webEsc(emergencyId[i]))
                        .append("'>Download PDF</a></p></div>");
                if (!nextUpdate.isEmpty()) b.append(webAutoRefreshScript());
            }
        }
        webHtml(ex, 200, "Track Emergency", b.toString());
    }


    // ---------- admin pages ----------

    static void webAdmin(HttpExchange ex) throws Exception {
        String[] s = webSession(ex);
        if (s == null) {
            webRedirect(ex, webAdminExists() ? "/login" : "/setup");
            return;
        }
        AdminUser admin = AdminFactory.create(s[0], s[1]);
        int active = 0;
        int resolved = 0;
        int critical = 0;
        for (int i = 0; i < emergencyCount; i++) {
            if (isResolvedStatus(emergencyStatus[i])) {
                resolved++;
            } else {
                active++;
                if ("CRITICAL".equalsIgnoreCase(emergencyPriority[i])) critical++;
            }
        }

        StringBuilder b = new StringBuilder();
        String note = webMessage(webQuery(ex).get("msg"));
        if (!note.isEmpty()) {
            b.append("<div class='msg ").append(note.startsWith("Your") || note.startsWith("Invalid") || note.startsWith("Only") ? "err" : "ok")
                    .append("'>").append(webEsc(note)).append("</div>");
        }
        b.append("<div class='card'><h2>Admin Dashboard</h2><p>Logged in as <b>").append(webEsc(s[0]))
                .append("</b> (").append(webEsc(s[1])).append(") &middot; ").append(webEsc(admin.getUserType())).append("</p>");
        b.append("<a class='btn' href='/reports.pdf'>&darr; Download all reports (PDF)</a> ");
        b.append("<a class='btn gray' href='/reports.txt'>&darr; Download emergengy.txt</a>");
        if (AUTO_PROGRESS_ENABLED) {
            b.append("<p class='muted'>Automatic progress: ACKNOWLEDGED after ").append(minutesText(AUTO_STEP_MILLIS))
                    .append(", RESPONDING after ").append(minutesText(2 * AUTO_STEP_MILLIS))
                    .append(", RESOLVED after ").append(minutesText(AUTO_RESOLVE_MILLIS))
                    .append(". This page refreshes itself.</p>");
        }
        b.append("<p class='muted'>Resolved emergencies can be removed with the Remove button. "
                + "Emergency IDs (EMG1001-EMG2000) are reassigned to later reports after 1000 IDs have been issued.</p>");
        b.append("</div>");

        b.append("<div class='grid'>");
        b.append("<div class='card stat'><b>").append(emergencyCount).append("</b>Total reports</div>");
        b.append("<div class='card stat'><b>").append(active).append("</b>Active</div>");
        b.append("<div class='card stat'><b>").append(critical).append("</b>Critical &amp; active</div>");
        b.append("<div class='card stat'><b>").append(resolved).append("</b>Resolved</div></div>");

        b.append("<div class='card'><h2>All Emergency Reports</h2>");
        if (emergencyCount == 0) {
            b.append("<p class='muted'>No emergencies have been reported.</p>");
        } else {
            b.append("<div class='scroll'><table><tr><th>ID</th><th>Reporter</th><th>Type</th><th>Location</th>");
            b.append("<th>Time</th><th>Priority</th><th>Team</th><th>Status</th><th>Actions</th></tr>");
            for (int i = emergencyCount - 1; i >= 0; i--) {
                b.append("<tr><td><b>").append(webEsc(emergencyId[i])).append("</b></td><td>")
                        .append(webEsc(reporterName[i]));
                if (studentId[i] != null && !studentId[i].isEmpty()) {
                    b.append("<br><span class='muted'>").append(webEsc(studentId[i])).append("</span>");
                }
                b.append("</td><td>").append(webEsc(emergencyType[i])).append("</td><td>")
                        .append(webEsc(emergencyLocation[i])).append("</td><td>")
                        .append(webEsc(emergencyTime[i])).append("</td><td>")
                        .append(webBadge(emergencyPriority[i])).append("<br><span class='muted'>score ")
                        .append(priorityScore[i]).append("</span></td><td>")
                        .append(webEsc(assignedTeam[i])).append("</td><td><b>")
                        .append(webEsc(emergencyStatus[i])).append("</b></td><td>");

                if (admin.canManageEmergency(emergencyType[i])) {
                    b.append("<form class='inline' method='post' action='/admin/status'>");
                    b.append("<input type='hidden' name='id' value='").append(webEsc(emergencyId[i])).append("'>");
                    b.append("<select name='status'>");
                    for (String st : WEB_STATUSES) {
                        b.append("<option").append(st.equals(emergencyStatus[i]) ? " selected" : "").append(">")
                                .append(st).append("</option>");
                    }
                    b.append("</select><button class='btn small' type='submit'>Update</button></form>");
                } else {
                    b.append("<span class='muted'>No access to this type</span><br>");
                }
                if (admin.canReassignTeams()) {
                    b.append("<form class='inline' method='post' action='/admin/team'>");
                    b.append("<input type='hidden' name='id' value='").append(webEsc(emergencyId[i])).append("'>");
                    b.append("<select name='team'>");
                    for (String t : WEB_TEAMS) {
                        b.append("<option").append(t.equals(assignedTeam[i]) ? " selected" : "").append(">")
                                .append(webEsc(t)).append("</option>");
                    }
                    b.append("</select><button class='btn small gray' type='submit'>Reassign</button></form>");
                }
                if (isResolvedStatus(emergencyStatus[i]) && admin.canManageEmergency(emergencyType[i])) {
                    b.append("<form class='inline' method='post' action='/admin/remove' "
                            + "onsubmit=\"return confirm('Remove this resolved emergency from the list?');\">");
                    b.append("<input type='hidden' name='id' value='").append(webEsc(emergencyId[i])).append("'>");
                    b.append("<button class='btn small' type='submit'>Remove</button></form>");
                }
                b.append("<a href='/report.pdf?id=").append(webEsc(emergencyId[i])).append("'>PDF</a></td></tr>");
            }
            b.append("</table></div>");
        }
        b.append("</div>");

        if (admin.canCreateAdminAccounts()) {
            b.append("<div class='card'><h2>Create Additional Admin Account</h2>");
            b.append("<form method='post' action='/admin/newadmin'><div class='row'>");
            b.append("<div><label for='nu'>Username</label><input id='nu' name='username' maxlength='30' required></div>");
            b.append("<div><label for='nr'>Role</label><select id='nr' name='role'>");
            for (String r : WEB_ROLES) b.append("<option>").append(r).append("</option>");
            b.append("</select></div><div><label for='np'>Password (min 8 characters)</label>");
            b.append("<input id='np' name='password' type='password' required></div>");
            b.append("<div><label for='nc'>Confirm password</label><input id='nc' name='confirm' type='password' required></div></div>");
            b.append("<p><button class='btn' type='submit'>Create account</button></p></form></div>");
        }
        if (active > 0 && AUTO_PROGRESS_ENABLED) b.append(webAutoRefreshScript());
        webHtml(ex, 200, "Admin Dashboard", b.toString());
    }


    static void webUpdateStatus(HttpExchange ex) throws Exception {
        String[] s = webSession(ex);
        if (s == null) { webRedirect(ex, "/login"); return; }
        Map<String, String> f = webForm(ex);
        int i = findById(f.getOrDefault("id", ""));
        String status = f.getOrDefault("status", "");
        if (i < 0 || webIndexOf(WEB_STATUSES, status) < 0) { webRedirect(ex, "/admin?msg=bad"); return; }
        if (!AdminFactory.create(s[0], s[1]).canManageEmergency(emergencyType[i])) {
            webRedirect(ex, "/admin?msg=denied");
            return;
        }

        // Same rules as the console "Update Emergency Status"
        emergencyStatus[i] = status;
        if (status.equals("ACKNOWLEDGED") || status.equals("RESPONDING")) {
            if (acknowledgedTime[i] == null || acknowledgedTime[i].isEmpty()) acknowledgedTime[i] = getCurrentTime();
        }
        if (status.equals("RESPONDING")) {
            if (respondingTime[i] == null || respondingTime[i].isEmpty()) respondingTime[i] = getCurrentTime();
        }
        if (status.equals("RESOLVED")) resolvedTime[i] = getCurrentTime();

        saveData();
        logNotification("STATUS UPDATE", emergencyId[i], "Status changed to " + status + " (website, " + s[0] + ")");
        webRedirect(ex, "/admin?msg=status");
    }



    static void webRemove(HttpExchange ex) throws Exception {
        String[] s = webSession(ex);
        if (s == null) { webRedirect(ex, "/login"); return; }
        Map<String, String> f = webForm(ex);
        int i = findById(f.getOrDefault("id", "").trim());
        if (i < 0) { webRedirect(ex, "/admin?msg=bad"); return; }
        if (!AdminFactory.create(s[0], s[1]).canManageEmergency(emergencyType[i])) {
            webRedirect(ex, "/admin?msg=denied");
            return;
        }
        if (!isResolvedStatus(emergencyStatus[i])) { webRedirect(ex, "/admin?msg=notresolved"); return; }
        webRedirect(ex, removeResolvedEmergency(i, s[0]) ? "/admin?msg=removed" : "/admin?msg=bad");
    }


    static void webUpdateTeam(HttpExchange ex) throws Exception {
        String[] s = webSession(ex);
        if (s == null) { webRedirect(ex, "/login"); return; }
        Map<String, String> f = webForm(ex);
        int i = findById(f.getOrDefault("id", ""));
        String team = f.getOrDefault("team", "");
        if (i < 0 || webIndexOf(WEB_TEAMS, team) < 0) { webRedirect(ex, "/admin?msg=bad"); return; }
        if (!AdminFactory.create(s[0], s[1]).canReassignTeams()) { webRedirect(ex, "/admin?msg=denied"); return; }

        assignedTeam[i] = team;
        saveData();
        logNotification("TEAM REASSIGNED", emergencyId[i], "New assigned team: " + team + " (website, " + s[0] + ")");
        webRedirect(ex, "/admin?msg=team");
    }


    static void webNewAdmin(HttpExchange ex) throws Exception {
        String[] s = webSession(ex);
        if (s == null) { webRedirect(ex, "/login"); return; }
        if (!AdminFactory.create(s[0], s[1]).canCreateAdminAccounts()) { webRedirect(ex, "/admin?msg=denied"); return; }
        Map<String, String> f = webForm(ex);
        String role = f.getOrDefault("role", "");
        if (webIndexOf(WEB_ROLES, role) < 0) { webRedirect(ex, "/admin?msg=bad"); return; }
        String error = webCreateAdmin(f.getOrDefault("username", "").trim(), role,
                f.getOrDefault("password", ""), f.getOrDefault("confirm", ""));
        if (error != null) {
            webHtml(ex, 400, "Admin Dashboard", "<div class='msg err'>" + webEsc(error)
                    + "</div><p><a class='btn' href='/admin'>Back to dashboard</a></p>");
        } else {
            webRedirect(ex, "/admin?msg=admin");
        }
    }


    static void webReportsTxt(HttpExchange ex) throws Exception {
        if (webSession(ex) == null) { webRedirect(ex, "/login"); return; }
        writeReportsTextFile();
        byte[] data = Files.readAllBytes(Paths.get(REPORTS_TEXT_FILE));
        ex.getResponseHeaders().set("Content-Disposition", "attachment; filename=\"" + REPORTS_TEXT_FILE + "\"");
        webSend(ex, 200, "text/plain; charset=utf-8", data);
    }


    // ---------- PDF downloads ----------


    // ---------- automatic status progression ----------

    static int statusRank(String status) {
        if (status == null) return 0;
        if (isResolvedStatus(status)) return 3;
        if ("RESPONDING".equalsIgnoreCase(status)) return 2;
        if ("ACKNOWLEDGED".equalsIgnoreCase(status)) return 1;
        return 0;
    }


    static String formatTime(long millis) {
        return new SimpleDateFormat("dd-MM-yyyy HH:mm:ss").format(new Date(millis));
    }


    static String minutesText(long millis) {
        return String.format(java.util.Locale.ROOT, "%.1f min", millis / 60000.0);
    }


    static String autoProgressDescription() {
        if (!AUTO_PROGRESS_ENABLED) return "Automatic status progression is switched off.";
        return "Automatic progress : ACKNOWLEDGED after " + minutesText(AUTO_STEP_MILLIS)
                + ", RESPONDING after " + minutesText(2 * AUTO_STEP_MILLIS)
                + ", RESOLVED after " + minutesText(AUTO_RESOLVE_MILLIS);
    }


    static long reportStartMillis(int i) {
        long t = reportEpochMillis[i];
        return t > 0 ? t : parseReportTime(emergencyTime[i]);
    }


    // Moves one report forward when its time is due. Never moves a status backwards.
    // The recorded times are the scheduled times (reported time + 2.5 / 5 / 10 minutes).
    static boolean autoProgressStatus(int i, long reportedAt, long elapsed) {
        if (!AUTO_PROGRESS_ENABLED) return false;

        String target;
        if (elapsed >= AUTO_RESOLVE_MILLIS) target = "RESOLVED";
        else if (elapsed >= 2 * AUTO_STEP_MILLIS) target = "RESPONDING";
        else if (elapsed >= AUTO_STEP_MILLIS) target = "ACKNOWLEDGED";
        else return false;

        int rank = statusRank(target);
        if (statusRank(emergencyStatus[i]) >= rank) return false;

        if (rank >= 1 && (acknowledgedTime[i] == null || acknowledgedTime[i].isEmpty())) {
            acknowledgedTime[i] = formatTime(reportedAt + AUTO_STEP_MILLIS);
        }
        if (rank >= 2 && (respondingTime[i] == null || respondingTime[i].isEmpty())) {
            respondingTime[i] = formatTime(reportedAt + 2 * AUTO_STEP_MILLIS);
        }
        if (rank >= 3) {
            resolvedTime[i] = formatTime(reportedAt + AUTO_RESOLVE_MILLIS);
        }
        emergencyStatus[i] = target;

        String note = "[AUTO] Status set to " + target + " by the automatic timer";
        investigationNotes[i] = (investigationNotes[i] == null || investigationNotes[i].isEmpty())
                ? note : investigationNotes[i] + " ; " + note;
        logNotification("AUTO STATUS", emergencyId[i], "Status automatically changed to " + target + ".");
        return true;
    }


    // Text such as "RESPONDING at 16-11-2026 23:24:11" for the next automatic change ("" if none).
    static String nextAutoUpdateText(int i) {
        if (!AUTO_PROGRESS_ENABLED) return "";
        long start = reportStartMillis(i);
        if (start <= 0 || isResolvedStatus(emergencyStatus[i])) return "";
        String[] names = {"ACKNOWLEDGED", "RESPONDING", "RESOLVED"};
        long[] after = {AUTO_STEP_MILLIS, 2 * AUTO_STEP_MILLIS, AUTO_RESOLVE_MILLIS};
        for (int k = 0; k < names.length; k++) {
            if (statusRank(emergencyStatus[i]) < statusRank(names[k])) {
                return names[k] + " at " + formatTime(start + after[k]);
            }
        }
        return "";
    }


    // "time  (after 0h 2m 30s)" or "Pending"
    static String timingText(String time, long start) {
        if (time == null || time.isEmpty()) return "Pending";
        long t = parseReportTime(time);
        if (t > 0 && start > 0) return time + "  (after " + formatDuration(t - start) + ")";
        return time;
    }


    static void addDetailLines(List<String> l, int i, boolean full, boolean resolvedStage) {
        l.add("Emergency ID     : " + cleanText(emergencyId[i]));
        if (full) {
            l.add("Reported By      : " + cleanText(reporterName[i]));
            if (studentId[i] != null && !studentId[i].isEmpty()) {
                l.add("Student/Staff ID : " + cleanText(studentId[i]));
            }
        }
        l.add("Type             : " + cleanText(emergencyType[i]));
        l.add("Location         : " + cleanText(emergencyLocation[i]));
        l.add("Priority Score   : " + priorityScore[i]);
        l.add("Priority         : " + cleanText(emergencyPriority[i]));
        if (resolvedStage) {
            l.add("Assigned Team    : " + cleanText(assignedTeam[i]));
        } else {
            l.add("Assigned Team    : " + cleanText(getTeam(emergencyType[i])) + " (auto-assigned)");
        }
        if (full && !resolvedStage && attachmentPath[i] != null && !attachmentPath[i].isEmpty()) {
            l.add("Attachment       : " + cleanText(attachmentPath[i]));
        }
        if (full && resolvedStage) {
            if (investigationNotes[i] != null && !investigationNotes[i].isEmpty()) {
                l.add("Notes            : " + cleanText(investigationNotes[i]));
            }
            if (feedbackRating[i] > 0) {
                l.add("Feedback         : " + feedbackRating[i] + "/5 - " + cleanText(feedbackText[i]));
            }
        }
    }


    // Every report is shown two ways: [1] as it was REPORTED, [2] as it is / was RESOLVED.
    // Both parts carry all the details. full = true adds private details (admins / text file).
    static List<String> reportLines(int i, boolean full) {
        final String rule = "================================================================================";
        final String thin = "--------------------------------------------------------------------------------";
        List<String> l = new ArrayList<>();
        long start = parseReportTime(emergencyTime[i]);   // same whole-second time that is printed
        if (start <= 0) start = reportStartMillis(i);
        boolean resolved = isResolvedStatus(emergencyStatus[i]);

        l.add(rule);
        l.add("EMERGENCY " + cleanText(emergencyId[i]));
        l.add(rule);
        l.add("[1] WHEN IT WAS REPORTED");
        l.add(thin);
        l.add("Status           : REPORTED");
        l.add("Reported At      : " + cleanText(emergencyTime[i]));
        addDetailLines(l, i, full, false);
        l.add("Recommended      : " + getRecommendedAction(emergencyPriority[i]));
        l.add("");

        l.add(resolved ? "[2] WHEN IT WAS RESOLVED" : "[2] CURRENT STATUS (NOT RESOLVED YET)");
        l.add(thin);
        l.add("Status           : " + cleanText(emergencyStatus[i]));
        l.add("Acknowledged At  : " + timingText(acknowledgedTime[i], start));
        l.add("Responding At    : " + timingText(respondingTime[i], start));
        if (resolved) {
            l.add("Resolved At      : " + timingText(resolvedTime[i], start));
            long resolvedMillis = parseReportTime(resolvedTime[i]);
            if (resolvedMillis > 0 && start > 0) {
                l.add("Total Time       : " + formatDuration(resolvedMillis - start));
            }
        } else {
            String next = nextAutoUpdateText(i);
            l.add("Resolved At      : Pending" + (AUTO_PROGRESS_ENABLED && start > 0
                    ? " (automatic at " + formatTime(start + AUTO_RESOLVE_MILLIS) + ")" : ""));
            if (!next.isEmpty()) l.add("Next Update      : " + next);
        }
        addDetailLines(l, i, full, true);
        l.add("");
        return l;
    }


    static void webAllReportsPdf(HttpExchange ex) throws Exception {
        if (webSession(ex) == null) { webRedirect(ex, "/login"); return; }
        List<String> lines = new ArrayList<>();
        lines.add("SMART CAMPUS EMERGENCY REPORTS");
        lines.add("East West Institute of Technology");
        lines.add("Generated: " + getCurrentTime());
        lines.add("Total reports: " + emergencyCount);
        lines.add(autoProgressDescription());
        lines.add("");
        lines.add("");
        for (int i = 0; i < emergencyCount; i++) {
            lines.addAll(reportLines(i, true));
            lines.add("");
        }
        if (emergencyCount == 0) lines.add("No emergencies have been reported.");
        byte[] pdf = buildPdf(lines);

        // Keep a local copy of every downloaded PDF.
        String stamp = new SimpleDateFormat("yyyyMMdd_HHmmss").format(new Date());
        String fileName = "all_reports_" + stamp + ".pdf";
        try {
            Files.createDirectories(Paths.get(PDF_FOLDER));
            Files.write(Paths.get(PDF_FOLDER, fileName), pdf);
        } catch (Exception e) {
            System.out.println("Could not save a local PDF copy: " + e.getMessage());
        }
        ex.getResponseHeaders().set("Content-Disposition", "attachment; filename=\"" + fileName + "\"");
        webSend(ex, 200, "application/pdf", pdf);
    }


    static void webSingleReportPdf(HttpExchange ex) throws Exception {
        int i = findById(webQuery(ex).getOrDefault("id", "").trim());
        if (i < 0) {
            webHtml(ex, 404, "Not Found", "<div class='card'><h2>Emergency ID not found</h2>"
                    + "<p><a href='/track'>Try again</a></p></div>");
            return;
        }
        boolean isAdmin = webSession(ex) != null;
        List<String> lines = new ArrayList<>();
        lines.add("SMART CAMPUS EMERGENCY REPORT");
        lines.add("East West Institute of Technology");
        lines.add("Generated: " + getCurrentTime());
        lines.add("================================================================================");
        lines.add("");
        lines.addAll(reportLines(i, isAdmin));
        byte[] pdf = buildPdf(lines);
        ex.getResponseHeaders().set("Content-Disposition",
                "attachment; filename=\"" + emergencyId[i].replaceAll("[^A-Za-z0-9_-]", "_") + ".pdf\"");
        webSend(ex, 200, "application/pdf", pdf);
    }


    // Minimal PDF writer (plain text pages, Courier font) - no external library needed.
    static void pdfWrite(ByteArrayOutputStream out, String s) {
        byte[] b = s.getBytes(StandardCharsets.ISO_8859_1);
        out.write(b, 0, b.length);
    }


    static String pdfText(String s) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '(' || c == ')' || c == '\\') b.append('\\').append(c);
            else if (c < 32 || c > 255) b.append('?');
            else b.append(c);
        }
        return b.toString();
    }


    static byte[] buildPdf(List<String> lines) {
        final int perPage = 60;
        final int width = 84;

        List<String> wrapped = new ArrayList<>();
        for (String line : lines) {
            String t = line == null ? "" : line;
            if (t.length() <= width) {
                wrapped.add(t);
                continue;
            }
            int pos = 0;
            while (pos < t.length()) {
                int end = Math.min(t.length(), pos + width);
                if (end < t.length()) {
                    int space = t.lastIndexOf(' ', end);
                    if (space > pos + 20) end = space;
                }
                wrapped.add((pos == 0 ? "" : "    ") + t.substring(pos, end).replaceAll("\\s+$", ""));
                pos = end;
                while (pos < t.length() && t.charAt(pos) == ' ') pos++;
            }
        }

        int pageCount = Math.max(1, (wrapped.size() + perPage - 1) / perPage);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        List<Integer> offsets = new ArrayList<>();

        pdfWrite(out, "%PDF-1.4\n");
        offsets.add(out.size());
        pdfWrite(out, "1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n");

        StringBuilder kids = new StringBuilder();
        for (int p = 0; p < pageCount; p++) kids.append(4 + 2 * p).append(" 0 R ");
        offsets.add(out.size());
        pdfWrite(out, "2 0 obj\n<< /Type /Pages /Kids [" + kids + "] /Count " + pageCount + " >>\nendobj\n");

        offsets.add(out.size());
        pdfWrite(out, "3 0 obj\n<< /Type /Font /Subtype /Type1 /BaseFont /Courier /Encoding /WinAnsiEncoding >>\nendobj\n");

        for (int p = 0; p < pageCount; p++) {
            StringBuilder c = new StringBuilder();
            c.append("BT /F1 9 Tf 12 TL 50 792 Td\n");
            int from = p * perPage;
            int to = Math.min(wrapped.size(), from + perPage);
            for (int k = from; k < to; k++) {
                c.append("(").append(pdfText(wrapped.get(k))).append(") Tj T*\n");
            }
            c.append("ET\nBT /F1 8 Tf 50 30 Td (Page ").append(p + 1).append(" of ").append(pageCount).append(") Tj ET\n");
            byte[] content = c.toString().getBytes(StandardCharsets.ISO_8859_1);

            offsets.add(out.size());
            pdfWrite(out, (4 + 2 * p) + " 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] "
                    + "/Resources << /Font << /F1 3 0 R >> >> /Contents " + (5 + 2 * p) + " 0 R >>\nendobj\n");
            offsets.add(out.size());
            pdfWrite(out, (5 + 2 * p) + " 0 obj\n<< /Length " + content.length + " >>\nstream\n");
            out.write(content, 0, content.length);
            pdfWrite(out, "endstream\nendobj\n");
        }

        int xrefPos = out.size();
        StringBuilder x = new StringBuilder();
        x.append("xref\n0 ").append(offsets.size() + 1).append("\n0000000000 65535 f \n");
        for (int off : offsets) x.append(String.format(java.util.Locale.ROOT, "%010d 00000 n \n", off));
        x.append("trailer\n<< /Size ").append(offsets.size() + 1).append(" /Root 1 0 R >>\nstartxref\n")
                .append(xrefPos).append("\n%%EOF\n");
        pdfWrite(out, x.toString());
        return out.toByteArray();
    }

}
