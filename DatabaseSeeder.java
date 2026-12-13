import java.sql.*;
import java.util.*;

/**
 * Handles schema creation, non-destructive migration of existing railway.db files,
 * and seeding of 40 stations, 64 trains, 320+ route stops, sample bookings, and reviews.
 */
public class DatabaseSeeder {

    public static void initAndSeed(String dbUrl) throws SQLException {
        try (Connection conn = DriverManager.getConnection(dbUrl);
             Statement stmt = conn.createStatement()) {

            // 1. Ensure core tables exist
            stmt.execute("CREATE TABLE IF NOT EXISTS trains (" +
                    "train_no INT PRIMARY KEY, train_name VARCHAR(100), source VARCHAR(50), " +
                    "destination VARCHAR(50), departure_time VARCHAR(20), " +
                    "seats_1ac INT, seats_2ac INT, seats_3ac INT, seats_sl INT, " +
                    "fare_1ac DOUBLE, fare_2ac DOUBLE, fare_3ac DOUBLE, fare_sl DOUBLE)");

            stmt.execute("CREATE TABLE IF NOT EXISTS bookings (" +
                    "pnr VARCHAR(15) PRIMARY KEY, train_no INT, coach_type VARCHAR(10), " +
                    "passenger_count INT, passenger_summary TEXT, total_fare DOUBLE, status VARCHAR(20))");

            // 2. Non-destructive schema migration for existing railway.db
            ensureColumn(conn, "trains", "arrival_time", "VARCHAR(20) DEFAULT ''");
            ensureColumn(conn, "trains", "duration", "VARCHAR(20) DEFAULT ''");
            ensureColumn(conn, "trains", "distance_km", "INT DEFAULT 0");
            ensureColumn(conn, "trains", "train_type", "VARCHAR(30) DEFAULT 'Superfast'");
            ensureColumn(conn, "trains", "running_days", "VARCHAR(40) DEFAULT 'Daily'");
            ensureColumn(conn, "trains", "pantry", "INT DEFAULT 1");
            ensureColumn(conn, "trains", "rating", "DOUBLE DEFAULT 4.4");

            ensureColumn(conn, "bookings", "journey_date", "VARCHAR(20) DEFAULT ''");
            ensureColumn(conn, "bookings", "quota", "VARCHAR(20) DEFAULT 'GENERAL'");
            ensureColumn(conn, "bookings", "meal_preference", "VARCHAR(30) DEFAULT 'None'");
            ensureColumn(conn, "bookings", "contact_phone", "VARCHAR(20) DEFAULT ''");
            ensureColumn(conn, "bookings", "contact_email", "VARCHAR(80) DEFAULT ''");
            ensureColumn(conn, "bookings", "booked_at", "VARCHAR(30) DEFAULT ''");
            ensureColumn(conn, "bookings", "refund_amount", "DOUBLE DEFAULT 0");

            // 3. New relational tables
            stmt.execute("CREATE TABLE IF NOT EXISTS stations (" +
                    "station_code VARCHAR(10) PRIMARY KEY, station_name VARCHAR(80), " +
                    "state VARCHAR(50), zone VARCHAR(20), platforms INT, category VARCHAR(10))");

            stmt.execute("CREATE TABLE IF NOT EXISTS train_routes (" +
                    "id INTEGER PRIMARY KEY AUTOINCREMENT, train_no INT, stop_seq INT, " +
                    "station_code VARCHAR(10), station_name VARCHAR(80), " +
                    "arrival_time VARCHAR(20), departure_time VARCHAR(20), " +
                    "halt_mins INT, distance_km INT, platform_no INT)");

            stmt.execute("CREATE TABLE IF NOT EXISTS passengers (" +
                    "id INTEGER PRIMARY KEY AUTOINCREMENT, pnr VARCHAR(15), name VARCHAR(80), " +
                    "age INT, gender VARCHAR(15), berth_pref VARCHAR(25), assigned_seat VARCHAR(20), fare DOUBLE)");

            stmt.execute("CREATE TABLE IF NOT EXISTS train_reviews (" +
                    "id INTEGER PRIMARY KEY AUTOINCREMENT, train_no INT, reviewer_name VARCHAR(60), " +
                    "rating INT, comment TEXT, created_at VARCHAR(30))");

            conn.setAutoCommit(false);
            try {
                seedStations(conn);
                seedTrains(conn);
                seedRoutesIfEmpty(conn);
                seedBookingsIfEmpty(conn);
                seedReviewsIfEmpty(conn);
                conn.commit();
            } catch (SQLException e) {
                conn.rollback();
                throw e;
            }
        }
    }

    private static void ensureColumn(Connection conn, String table, String colName, String definition) throws SQLException {
        Set<String> cols = new HashSet<>();
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("PRAGMA table_info(" + table + ")")) {
            while (rs.next()) {
                cols.add(rs.getString("name").toLowerCase());
            }
        }
        if (!cols.contains(colName.toLowerCase())) {
            try (Statement st = conn.createStatement()) {
                st.execute("ALTER TABLE " + table + " ADD COLUMN " + colName + " " + definition);
            }
        }
    }

    private static void seedStations(Connection conn) throws SQLException {
        String[][] stations = {
            {"NDLS", "New Delhi", "Delhi", "NR", "16", "A1"},
            {"CDG", "Chandigarh", "Chandigarh", "NR", "6", "A1"},
            {"MMCT", "Mumbai", "Maharashtra", "WR", "9", "A1"},
            {"HWH", "Kolkata", "West Bengal", "ER", "23", "A1"},
            {"SBC", "Bengaluru", "Karnataka", "SWR", "10", "A1"},
            {"ASR", "Amritsar", "Punjab", "NR", "7", "A1"},
            {"JP", "Jaipur", "Rajasthan", "NWR", "7", "A1"},
            {"LKO", "Lucknow", "Uttar Pradesh", "NR", "9", "A1"},
            {"MAS", "Chennai", "Tamil Nadu", "SR", "12", "A1"},
            {"MAO", "Goa (Madgaon)", "Goa", "KR", "3", "A"},
            {"BSB", "Varanasi", "Uttar Pradesh", "NR", "9", "A1"},
            {"PNBE", "Patna", "Bihar", "ECR", "10", "A1"},
            {"BPL", "Bhopal", "Madhya Pradesh", "WCR", "6", "A1"},
            {"HYB", "Hyderabad", "Telangana", "SCR", "10", "A1"},
            {"ADI", "Ahmedabad", "Gujarat", "WR", "12", "A1"},
            {"PUNE", "Pune", "Maharashtra", "CR", "6", "A1"},
            {"DDN", "Dehradun", "Uttarakhand", "NR", "5", "A"},
            {"JAT", "Jammu Tawi", "Jammu & Kashmir", "NR", "3", "A1"},
            {"GHY", "Guwahati", "Assam", "NFR", "7", "A1"},
            {"ERS", "Kochi", "Kerala", "SR", "6", "A1"},
            {"SVDK", "Katra", "Jammu & Kashmir", "NR", "3", "A"},
            {"AGC", "Agra Cantt", "Uttar Pradesh", "NCR", "6", "A1"},
            {"CNB", "Kanpur Central", "Uttar Pradesh", "NCR", "10", "A1"},
            {"PRYJ", "Prayagraj", "Uttar Pradesh", "NCR", "10", "A1"},
            {"NGP", "Nagpur", "Maharashtra", "CR", "8", "A1"},
            {"BZA", "Vijayawada", "Andhra Pradesh", "SCR", "10", "A1"},
            {"BBS", "Bhubaneswar", "Odisha", "ECoR", "6", "A1"},
            {"INDB", "Indore", "Madhya Pradesh", "WR", "6", "A1"},
            {"UDZ", "Udaipur", "Rajasthan", "NWR", "5", "A"},
            {"ST", "Surat", "Gujarat", "WR", "4", "A1"},
            {"BRC", "Vadodara", "Gujarat", "WR", "7", "A1"},
            {"KOTA", "Kota", "Rajasthan", "WCR", "4", "A1"},
            {"JHS", "Jhansi", "Uttar Pradesh", "NCR", "8", "A1"},
            {"GWL", "Gwalior", "Madhya Pradesh", "NCR", "4", "A1"},
            {"UMB", "Ambala Cantt", "Haryana", "NR", "7", "A1"},
            {"LDH", "Ludhiana", "Punjab", "NR", "7", "A1"},
            {"DDU", "Pt DD Upadhyaya", "Uttar Pradesh", "ECR", "8", "A1"},
            {"RNC", "Ranchi", "Jharkhand", "SER", "6", "A"},
            {"TVC", "Thiruvananthapuram", "Kerala", "SR", "5", "A1"},
            {"MYS", "Mysuru", "Karnataka", "SWR", "6", "A"}
        };
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT OR IGNORE INTO stations (station_code, station_name, state, zone, platforms, category) VALUES (?, ?, ?, ?, ?, ?)")) {
            for (String[] s : stations) {
                ps.setString(1, s[0]);
                ps.setString(2, s[1]);
                ps.setString(3, s[2]);
                ps.setString(4, s[3]);
                ps.setInt(5, Integer.parseInt(s[4]));
                ps.setString(6, s[5]);
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }

    private static final Object[][] TRAIN_CATALOG = {
        // Original 24 trains with enriched metadata
        {12011, "Kalka Shatabdi Express", "New Delhi", "Chandigarh", "07:40 AM", "11:05 AM", "3h 25m", 244, "Shatabdi", "Daily", 1, 4.7, 10, 20, 30, 40, 1450.0, 1020.0, 740.0, 480.0},
        {12005, "Kalka Shatabdi (Evening)", "New Delhi", "Chandigarh", "05:15 PM", "08:40 PM", "3h 25m", 244, "Shatabdi", "Daily", 1, 4.6, 8, 18, 28, 35, 1450.0, 1020.0, 740.0, 480.0},
        {12012, "Chandigarh Shatabdi Return", "Chandigarh", "New Delhi", "06:23 PM", "09:50 PM", "3h 27m", 244, "Shatabdi", "Daily", 1, 4.7, 10, 22, 32, 42, 1450.0, 1020.0, 740.0, 480.0},
        {12951, "Mumbai Rajdhani Express", "New Delhi", "Mumbai", "04:55 PM", "08:35 AM", "15h 40m", 1384, "Rajdhani", "Daily", 1, 4.9, 8, 16, 25, 35, 3850.0, 2650.0, 1890.0, 1120.0},
        {12952, "New Delhi Rajdhani Express", "Mumbai", "New Delhi", "05:00 PM", "08:32 AM", "15h 32m", 1384, "Rajdhani", "Daily", 1, 4.9, 8, 18, 26, 36, 3850.0, 2650.0, 1890.0, 1120.0},
        {12301, "Howrah Rajdhani Express", "New Delhi", "Kolkata", "04:50 PM", "09:55 AM", "17h 05m", 1451, "Rajdhani", "Daily", 1, 4.8, 6, 15, 24, 30, 3600.0, 2490.0, 1780.0, 1050.0},
        {12627, "Karnataka Express", "New Delhi", "Bengaluru", "08:20 PM", "12:00 PM", "39h 40m", 2407, "Superfast", "Daily", 1, 4.3, 12, 22, 35, 50, 4200.0, 2890.0, 2050.0, 1280.0},
        {12029, "Swarna Shatabdi Express", "New Delhi", "Amritsar", "07:20 AM", "01:25 PM", "6h 05m", 448, "Shatabdi", "Except Thu", 1, 4.6, 10, 20, 32, 45, 1650.0, 1150.0, 820.0, 560.0},
        {12015, "Ajmer Shatabdi Express", "New Delhi", "Jaipur", "06:05 AM", "10:40 AM", "4h 35m", 308, "Shatabdi", "Daily", 1, 4.5, 12, 20, 30, 42, 1380.0, 960.0, 690.0, 450.0},
        {12419, "Gomti Express", "New Delhi", "Lucknow", "12:25 PM", "09:30 PM", "9h 05m", 512, "Superfast", "Daily", 0, 4.1, 8, 18, 28, 48, 1520.0, 1080.0, 760.0, 490.0},
        {12621, "Tamil Nadu Express", "New Delhi", "Chennai", "09:05 PM", "06:35 AM", "33h 30m", 2182, "Superfast", "Daily", 1, 4.6, 10, 20, 34, 45, 4100.0, 2790.0, 1980.0, 1210.0},
        {12779, "Goa Express", "New Delhi", "Goa (Madgaon)", "03:15 PM", "05:40 AM", "38h 25m", 2138, "Superfast", "Daily", 1, 4.4, 6, 14, 26, 38, 3950.0, 2710.0, 1920.0, 1180.0},
        {22436, "Vande Bharat Express", "New Delhi", "Varanasi", "06:00 AM", "02:00 PM", "8h 00m", 759, "Vande Bharat", "Except Thu", 1, 4.9, 14, 24, 38, 52, 2850.0, 1990.0, 1420.0, 920.0},
        {12309, "Rajendra Nagar Rajdhani", "New Delhi", "Patna", "05:10 PM", "04:40 AM", "11h 30m", 1001, "Rajdhani", "Daily", 1, 4.7, 8, 18, 28, 36, 3100.0, 2150.0, 1540.0, 980.0},
        {12002, "Bhopal Shatabdi Express", "New Delhi", "Bhopal", "06:00 AM", "02:35 PM", "8h 35m", 705, "Shatabdi", "Daily", 1, 4.8, 10, 20, 30, 40, 2150.0, 1520.0, 1080.0, 690.0},
        {12724, "Telangana Express", "New Delhi", "Hyderabad", "04:00 PM", "05:00 PM", "25h 00m", 1677, "Superfast", "Daily", 1, 4.5, 8, 18, 28, 44, 3750.0, 2580.0, 1840.0, 1140.0},
        {12958, "Swarna Jayanti Rajdhani", "New Delhi", "Ahmedabad", "07:55 PM", "09:40 AM", "13h 45m", 934, "Rajdhani", "Daily", 1, 4.7, 10, 18, 28, 38, 2950.0, 2040.0, 1460.0, 910.0},
        {12164, "Mumbai LTT - Chennai Exp", "Mumbai", "Chennai", "06:45 PM", "04:15 PM", "21h 30m", 1279, "Superfast", "Daily", 1, 4.2, 8, 16, 26, 40, 3400.0, 2320.0, 1650.0, 1020.0},
        {12123, "Deccan Queen Express", "Mumbai", "Pune", "05:10 PM", "08:25 PM", "3h 15m", 192, "Superfast", "Daily", 1, 4.8, 12, 24, 36, 48, 980.0, 690.0, 490.0, 310.0},
        {12017, "Dehradun Shatabdi Express", "New Delhi", "Dehradun", "06:45 AM", "12:55 PM", "6h 10m", 314, "Shatabdi", "Daily", 1, 4.6, 10, 20, 32, 42, 1580.0, 1110.0, 790.0, 510.0},
        {12425, "Jammu Rajdhani Express", "New Delhi", "Jammu Tawi", "08:40 PM", "05:00 AM", "8h 20m", 577, "Rajdhani", "Daily", 1, 4.7, 8, 16, 26, 36, 2490.0, 1740.0, 1250.0, 780.0},
        {12424, "Dibrugarh Rajdhani Exp", "New Delhi", "Guwahati", "04:20 PM", "07:05 PM", "26h 45m", 1875, "Rajdhani", "Daily", 1, 4.6, 6, 14, 24, 34, 4350.0, 2980.0, 2120.0, 1340.0},
        {12625, "Kerala Express", "New Delhi", "Kochi", "08:10 PM", "09:20 AM", "37h 10m", 2823, "Superfast", "Daily", 1, 4.4, 8, 18, 30, 46, 4450.0, 3050.0, 2190.0, 1390.0},
        {22477, "Vande Bharat Express", "New Delhi", "Katra", "06:00 AM", "02:00 PM", "8h 00m", 655, "Vande Bharat", "Except Tue", 1, 4.9, 12, 22, 34, 46, 2650.0, 1840.0, 1310.0, 840.0},

        // 40 New Trains expanding coverage across India
        {22415, "Vande Bharat (Katra Return)", "Katra", "New Delhi", "03:00 PM", "11:00 PM", "8h 00m", 655, "Vande Bharat", "Except Tue", 1, 4.8, 12, 22, 34, 44, 2650.0, 1840.0, 1310.0, 840.0},
        {22435, "Vande Bharat (Varanasi Ret)", "Varanasi", "New Delhi", "03:00 PM", "11:00 PM", "8h 00m", 759, "Vande Bharat", "Except Thu", 1, 4.9, 14, 24, 38, 50, 2850.0, 1990.0, 1420.0, 920.0},
        {20901, "Mumbai-Ahmedabad Vande Bharat", "Mumbai", "Ahmedabad", "06:00 AM", "11:25 AM", "5h 25m", 491, "Vande Bharat", "Except Sun", 1, 4.8, 14, 26, 38, 48, 2290.0, 1590.0, 1140.0, 720.0},
        {20902, "Ahmedabad-Mumbai Vande Bharat", "Ahmedabad", "Mumbai", "02:05 PM", "07:30 PM", "5h 25m", 491, "Vande Bharat", "Except Sun", 1, 4.8, 14, 26, 38, 48, 2290.0, 1590.0, 1140.0, 720.0},
        {20607, "Chennai-Mysuru Vande Bharat", "Chennai", "Bengaluru", "05:50 AM", "10:20 AM", "4h 30m", 362, "Vande Bharat", "Except Wed", 1, 4.8, 12, 24, 36, 46, 1890.0, 1320.0, 960.0, 610.0},
        {20608, "Bengaluru-Chennai Vande Bharat", "Bengaluru", "Chennai", "02:50 PM", "07:20 PM", "4h 30m", 362, "Vande Bharat", "Except Wed", 1, 4.8, 12, 24, 36, 46, 1890.0, 1320.0, 960.0, 610.0},
        {12007, "Chennai-Bengaluru Shatabdi", "Chennai", "Bengaluru", "06:00 AM", "10:55 AM", "4h 55m", 362, "Shatabdi", "Except Thu", 1, 4.6, 10, 22, 34, 44, 1690.0, 1190.0, 860.0, 540.0},
        {12008, "Bengaluru-Chennai Shatabdi", "Bengaluru", "Chennai", "04:15 PM", "09:20 PM", "5h 05m", 362, "Shatabdi", "Except Thu", 1, 4.6, 10, 22, 34, 44, 1690.0, 1190.0, 860.0, 540.0},
        {22223, "Mumbai-Goa Vande Bharat", "Mumbai", "Goa (Madgaon)", "05:25 AM", "01:10 PM", "7h 45m", 586, "Vande Bharat", "Except Fri", 1, 4.9, 12, 20, 32, 42, 2450.0, 1720.0, 1240.0, 790.0},
        {22224, "Goa-Mumbai Vande Bharat", "Goa (Madgaon)", "Mumbai", "02:40 PM", "10:25 PM", "7h 45m", 586, "Vande Bharat", "Except Fri", 1, 4.8, 12, 20, 32, 42, 2450.0, 1720.0, 1240.0, 790.0},
        {10103, "Mandovi Express", "Mumbai", "Goa (Madgaon)", "07:10 AM", "06:45 PM", "11h 35m", 580, "Express", "Daily", 1, 4.5, 6, 14, 28, 48, 2150.0, 1480.0, 1020.0, 480.0},
        {12051, "Janshatabdi Konkan Express", "Mumbai", "Goa (Madgaon)", "05:10 AM", "02:10 PM", "9h 00m", 580, "Shatabdi", "Daily", 1, 4.4, 8, 18, 30, 45, 1980.0, 1380.0, 950.0, 440.0},
        {22119, "Mumbai-Madgaon Tejas Express", "Mumbai", "Goa (Madgaon)", "05:50 AM", "02:40 PM", "8h 50m", 580, "Tejas", "Tue,Wed,Fri,Sat,Sun", 1, 4.7, 10, 20, 32, 40, 2390.0, 1680.0, 1190.0, 720.0},
        {12953, "August Kranti Rajdhani", "Mumbai", "New Delhi", "05:10 PM", "09:43 AM", "16h 33m", 1377, "Rajdhani", "Daily", 1, 4.7, 8, 18, 28, 38, 3780.0, 2590.0, 1850.0, 1090.0},
        {22209, "Mumbai-New Delhi Duronto", "Mumbai", "New Delhi", "11:00 PM", "03:55 PM", "16h 55m", 1384, "Duronto", "Tue,Fri", 1, 4.6, 8, 18, 30, 40, 3650.0, 2520.0, 1790.0, 1050.0},
        {12909, "Bandra-Hazrat Nizamuddin Garib Rath", "Mumbai", "New Delhi", "05:30 PM", "10:15 AM", "16h 45m", 1366, "Garib Rath", "Tue,Thu,Sat", 0, 4.2, 6, 16, 48, 56, 2890.0, 1950.0, 1190.0, 740.0},
        {12302, "Kolkata-New Delhi Rajdhani", "Kolkata", "New Delhi", "04:50 PM", "10:05 AM", "17h 15m", 1451, "Rajdhani", "Daily", 1, 4.8, 8, 16, 26, 34, 3600.0, 2490.0, 1780.0, 1050.0},
        {12259, "Sealdah-Bikaner Duronto", "Kolkata", "New Delhi", "05:00 PM", "11:00 AM", "18h 00m", 1447, "Duronto", "Mon,Wed,Thu,Sun", 1, 4.5, 8, 18, 28, 38, 3480.0, 2390.0, 1690.0, 990.0},
        {12313, "Sealdah Rajdhani Express", "Kolkata", "New Delhi", "04:50 PM", "10:50 AM", "18h 00m", 1458, "Rajdhani", "Daily", 1, 4.7, 8, 16, 26, 34, 3550.0, 2450.0, 1750.0, 1020.0},
        {12839, "Howrah-Chennai Mail", "Kolkata", "Chennai", "11:55 PM", "03:15 AM", "27h 20m", 1661, "Superfast", "Daily", 1, 4.3, 8, 18, 32, 52, 3550.0, 2420.0, 1690.0, 980.0},
        {12841, "Coromandel Express", "Kolkata", "Chennai", "03:20 PM", "04:50 PM", "25h 30m", 1662, "Superfast", "Daily", 1, 4.5, 10, 20, 34, 50, 3620.0, 2490.0, 1740.0, 1010.0},
        {12245, "Howrah-SMVT Bengaluru Duronto", "Kolkata", "Bengaluru", "10:50 AM", "03:50 PM", "29h 00m", 1945, "Duronto", "Tue,Wed,Fri,Sat,Sun", 1, 4.6, 8, 18, 32, 46, 3980.0, 2740.0, 1920.0, 1140.0},
        {22301, "Howrah-New Jalpaiguri Vande Bharat", "Kolkata", "Guwahati", "05:55 AM", "01:25 PM", "7h 30m", 561, "Vande Bharat", "Except Wed", 1, 4.8, 12, 24, 36, 44, 2450.0, 1720.0, 1210.0, 780.0},
        {12351, "Howrah-Rajendra Nagar Exp", "Kolkata", "Patna", "08:35 PM", "06:15 AM", "9h 40m", 532, "Express", "Daily", 0, 4.1, 6, 16, 30, 50, 1850.0, 1280.0, 890.0, 460.0},
        {22347, "Patna-Howrah Vande Bharat", "Patna", "Kolkata", "08:00 AM", "02:35 PM", "6h 35m", 532, "Vande Bharat", "Except Wed", 1, 4.7, 12, 22, 34, 42, 2150.0, 1520.0, 1080.0, 690.0},
        {12785, "Kacheguda-Bengaluru SF Exp", "Hyderabad", "Bengaluru", "07:05 PM", "06:10 AM", "11h 05m", 638, "Superfast", "Daily", 1, 4.4, 8, 18, 32, 48, 2280.0, 1580.0, 1120.0, 560.0},
        {20703, "Kacheguda-Yesvantpur Vande Bharat", "Hyderabad", "Bengaluru", "05:45 AM", "02:15 PM", "8h 30m", 612, "Vande Bharat", "Except Wed", 1, 4.8, 12, 24, 36, 44, 2550.0, 1790.0, 1280.0, 820.0},
        {12759, "Charminar Express", "Chennai", "Hyderabad", "06:10 PM", "06:35 AM", "12h 25m", 715, "Superfast", "Daily", 1, 4.3, 8, 18, 32, 48, 2420.0, 1690.0, 1190.0, 590.0},
        {12673, "Cheran Express", "Chennai", "Kochi", "10:00 PM", "09:15 AM", "11h 15m", 697, "Superfast", "Daily", 1, 4.4, 8, 18, 30, 48, 2380.0, 1650.0, 1160.0, 580.0},
        {11301, "Udyan Express", "Mumbai", "Bengaluru", "08:10 AM", "06:00 AM", "21h 50m", 1134, "Express", "Daily", 1, 4.2, 6, 16, 30, 52, 3150.0, 2180.0, 1520.0, 840.0},
        {11013, "Coimbatore Express", "Mumbai", "Bengaluru", "10:35 PM", "08:55 PM", "22h 20m", 1140, "Express", "Daily", 1, 4.1, 6, 14, 28, 48, 3120.0, 2150.0, 1490.0, 820.0},
        {12124, "Deccan Queen Return", "Pune", "Mumbai", "07:15 AM", "10:25 AM", "3h 10m", 192, "Superfast", "Daily", 1, 4.8, 12, 24, 36, 48, 980.0, 690.0, 490.0, 310.0},
        {12127, "Mumbai-Pune Intercity", "Mumbai", "Pune", "06:40 AM", "09:57 AM", "3h 17m", 192, "Superfast", "Daily", 0, 4.5, 8, 18, 32, 44, 920.0, 640.0, 450.0, 280.0},
        {12215, "Delhi Sarai Rohilla Garib Rath", "New Delhi", "Bandra", "08:55 AM", "07:35 AM", "22h 40m", 1412, "Garib Rath", "Mon,Tue,Thu,Sat", 0, 4.2, 6, 14, 46, 54, 2750.0, 1880.0, 1150.0, 710.0},
        {12985, "Jaipur Double Decker", "Jaipur", "New Delhi", "06:00 AM", "10:25 AM", "4h 25m", 304, "Superfast", "Daily", 1, 4.5, 10, 22, 34, 40, 1290.0, 890.0, 620.0, 410.0},
        {12986, "Delhi-Jaipur Double Decker", "New Delhi", "Jaipur", "05:35 PM", "10:05 PM", "4h 30m", 304, "Superfast", "Daily", 1, 4.5, 10, 22, 34, 40, 1290.0, 890.0, 620.0, 410.0},
        {12963, "Mewar Express", "New Delhi", "Udaipur", "06:25 PM", "07:15 AM", "12h 50m", 740, "Superfast", "Daily", 1, 4.4, 8, 18, 30, 46, 2550.0, 1780.0, 1260.0, 640.0},
        {20979, "Udaipur-Jaipur Vande Bharat", "Udaipur", "Jaipur", "07:55 AM", "02:10 PM", "6h 15m", 435, "Vande Bharat", "Except Tue", 1, 4.7, 12, 24, 36, 44, 1980.0, 1390.0, 990.0, 640.0},
        {12415, "Indore-New Delhi Intercity", "Indore", "New Delhi", "05:10 PM", "06:20 AM", "13h 10m", 825, "Superfast", "Daily", 1, 4.3, 8, 16, 28, 46, 2680.0, 1850.0, 1320.0, 670.0},
        {22823, "Bhubaneswar Rajdhani Exp", "Bhubaneswar", "New Delhi", "09:30 AM", "09:55 AM", "24h 25m", 1732, "Rajdhani", "Mon,Tue,Thu,Fri", 1, 4.7, 8, 16, 26, 36, 3920.0, 2690.0, 1920.0, 1140.0},
        {22812, "New Delhi-Bhubaneswar Rajdhani", "New Delhi", "Bhubaneswar", "05:05 PM", "05:30 PM", "24h 25m", 1732, "Rajdhani", "Mon,Fri", 1, 4.7, 8, 16, 26, 36, 3920.0, 2690.0, 1920.0, 1140.0},
        {20817, "Bhubaneswar-Delhi Tejas Raj", "Bhubaneswar", "New Delhi", "07:10 AM", "09:55 AM", "26h 45m", 1914, "Tejas", "Sat", 1, 4.8, 10, 18, 28, 38, 4050.0, 2790.0, 1990.0, 1180.0},
        {12004, "Lucknow Swarna Shatabdi", "New Delhi", "Lucknow", "06:10 AM", "12:55 PM", "6h 45m", 512, "Shatabdi", "Daily", 1, 4.7, 10, 22, 34, 44, 1790.0, 1250.0, 890.0, 550.0},
        {82501, "Lucknow-New Delhi Tejas Exp", "Lucknow", "New Delhi", "06:10 AM", "12:25 PM", "6h 15m", 512, "Tejas", "Except Tue", 1, 4.8, 12, 24, 36, 46, 1950.0, 1380.0, 990.0, 620.0},
        {22425, "Ayodhya-Anand Vihar Vande Bharat", "Varanasi", "New Delhi", "01:30 PM", "09:40 PM", "8h 10m", 765, "Vande Bharat", "Except Wed", 1, 4.8, 12, 22, 34, 44, 2820.0, 1960.0, 1400.0, 900.0},
        {12014, "Amritsar Shatabdi Express", "Amritsar", "New Delhi", "04:50 PM", "11:00 PM", "6h 10m", 448, "Shatabdi", "Daily", 1, 4.6, 10, 20, 32, 44, 1650.0, 1150.0, 820.0, 560.0},
        {12018, "Dehradun Shatabdi Return", "Dehradun", "New Delhi", "04:55 PM", "10:50 PM", "5h 55m", 314, "Shatabdi", "Daily", 1, 4.6, 10, 20, 32, 42, 1580.0, 1110.0, 790.0, 510.0},
        {12445, "Uttar Sampark Kranti", "New Delhi", "Katra", "08:50 PM", "08:05 AM", "11h 15m", 655, "Superfast", "Daily", 1, 4.4, 8, 18, 32, 50, 2390.0, 1660.0, 1180.0, 620.0},
        {20503, "Dibrugarh-Delhi Rajdhani", "Guwahati", "New Delhi", "07:05 AM", "01:35 PM", "30h 30m", 1875, "Rajdhani", "Daily", 1, 4.6, 6, 14, 24, 34, 4350.0, 2980.0, 2120.0, 1340.0},
        {22177, "Mahanagari Express", "Mumbai", "Varanasi", "12:10 AM", "03:45 AM", "27h 35m", 1509, "Superfast", "Daily", 1, 4.2, 8, 16, 28, 46, 3520.0, 2410.0, 1690.0, 990.0},
        {12957, "Swarna Jayanti Rajdhani Ret", "Ahmedabad", "New Delhi", "05:45 PM", "07:30 AM", "13h 45m", 934, "Rajdhani", "Daily", 1, 4.7, 10, 18, 28, 38, 2950.0, 2040.0, 1460.0, 910.0},
        {12701, "Hussainsagar Express", "Mumbai", "Hyderabad", "09:50 PM", "12:05 PM", "14h 15m", 790, "Superfast", "Daily", 1, 4.3, 8, 18, 30, 48, 2580.0, 1790.0, 1260.0, 620.0},
        {12702, "Hyderabad-Mumbai Express", "Hyderabad", "Mumbai", "02:45 PM", "04:55 AM", "14h 10m", 790, "Superfast", "Daily", 1, 4.3, 8, 18, 30, 48, 2580.0, 1790.0, 1260.0, 620.0},
        {12545, "Karmabhoomi Superfast", "Mumbai", "Patna", "02:30 PM", "09:15 PM", "30h 45m", 1712, "Superfast", "Tue,Fri", 1, 4.1, 6, 14, 28, 46, 3480.0, 2390.0, 1680.0, 960.0},
        {12295, "Sanghamitra Superfast", "Bengaluru", "Patna", "09:15 AM", "07:45 AM", "46h 30m", 2685, "Superfast", "Daily", 1, 4.3, 8, 18, 32, 50, 4390.0, 3010.0, 2140.0, 1320.0},
        {12079, "Jan Shatabdi Hubballi-BLR", "Bengaluru", "Goa (Madgaon)", "06:00 AM", "07:40 PM", "13h 40m", 635, "Shatabdi", "Daily", 1, 4.5, 8, 18, 30, 44, 2180.0, 1520.0, 1080.0, 560.0},
        {12677, "Ernakulam Intercity SF", "Bengaluru", "Kochi", "06:10 AM", "04:55 PM", "10h 45m", 591, "Superfast", "Daily", 1, 4.5, 8, 18, 30, 46, 2120.0, 1480.0, 1040.0, 540.0},
        {20839, "Ranchi-New Delhi Rajdhani", "Ranchi", "New Delhi", "06:10 PM", "10:55 AM", "16h 45m", 1315, "Rajdhani", "Wed,Sat", 1, 4.7, 8, 18, 28, 36, 3450.0, 2380.0, 1690.0, 1010.0},
        {12217, "Kerala Sampark Kranti", "Thiruvananthapuram", "Chandigarh", "09:15 AM", "02:30 AM", "41h 15m", 3150, "Superfast", "Mon,Sat", 1, 4.4, 6, 16, 28, 44, 4680.0, 3220.0, 2290.0, 1420.0},
        {12955, "Jaipur-Mumbai Superfast", "Mumbai", "Jaipur", "07:05 PM", "12:00 PM", "16h 55m", 1160, "Superfast", "Daily", 1, 4.5, 8, 18, 30, 48, 3080.0, 2120.0, 1490.0, 860.0}
    };

    private static void seedTrains(Connection conn) throws SQLException {
        String insertSql = "INSERT OR IGNORE INTO trains " +
                "(train_no, train_name, source, destination, departure_time, arrival_time, duration, distance_km, " +
                "train_type, running_days, pantry, rating, seats_1ac, seats_2ac, seats_3ac, seats_sl, " +
                "fare_1ac, fare_2ac, fare_3ac, fare_sl) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";

        String updateMetaSql = "UPDATE trains SET arrival_time=?, duration=?, distance_km=?, train_type=?, " +
                "running_days=?, pantry=?, rating=? WHERE train_no=? AND (arrival_time IS NULL OR arrival_time='')";

        try (PreparedStatement ins = conn.prepareStatement(insertSql);
             PreparedStatement upd = conn.prepareStatement(updateMetaSql)) {
            for (Object[] t : TRAIN_CATALOG) {
                ins.setInt(1, (Integer) t[0]);
                ins.setString(2, (String) t[1]);
                ins.setString(3, (String) t[2]);
                ins.setString(4, (String) t[3]);
                ins.setString(5, (String) t[4]);
                ins.setString(6, (String) t[5]);
                ins.setString(7, (String) t[6]);
                ins.setInt(8, (Integer) t[7]);
                ins.setString(9, (String) t[8]);
                ins.setString(10, (String) t[9]);
                ins.setInt(11, (Integer) t[10]);
                ins.setDouble(12, (Double) t[11]);
                ins.setInt(13, (Integer) t[12]);
                ins.setInt(14, (Integer) t[13]);
                ins.setInt(15, (Integer) t[14]);
                ins.setInt(16, (Integer) t[15]);
                ins.setDouble(17, (Double) t[16]);
                ins.setDouble(18, (Double) t[17]);
                ins.setDouble(19, (Double) t[18]);
                ins.setDouble(20, (Double) t[19]);
                ins.addBatch();

                upd.setString(1, (String) t[5]);
                upd.setString(2, (String) t[6]);
                upd.setInt(3, (Integer) t[7]);
                upd.setString(4, (String) t[8]);
                upd.setString(5, (String) t[9]);
                upd.setInt(6, (Integer) t[10]);
                upd.setDouble(7, (Double) t[11]);
                upd.setInt(8, (Integer) t[0]);
                upd.addBatch();
            }
            ins.executeBatch();
            upd.executeBatch();
        }
    }

    private static void seedRoutesIfEmpty(Connection conn) throws SQLException {
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM train_routes")) {
            if (rs.next() && rs.getInt(1) > 0) return;
        }

        // Corridor junction lookup for realistic intermediate stops
        Map<String, String[][]> corridorStops = new HashMap<>();
        corridorStops.put("New Delhi->Chandigarh", new String[][]{{"NDLS","New Delhi","1"},{"UMB","Ambala Cantt","3"},{"CDG","Chandigarh","1"}});
        corridorStops.put("Chandigarh->New Delhi", new String[][]{{"CDG","Chandigarh","1"},{"UMB","Ambala Cantt","2"},{"NDLS","New Delhi","4"}});
        corridorStops.put("New Delhi->Mumbai", new String[][]{{"NDLS","New Delhi","3"},{"KOTA","Kota","1"},{"BRC","Vadodara","2"},{"ST","Surat","1"},{"MMCT","Mumbai","1"}});
        corridorStops.put("Mumbai->New Delhi", new String[][]{{"MMCT","Mumbai","1"},{"ST","Surat","2"},{"BRC","Vadodara","1"},{"KOTA","Kota","2"},{"NDLS","New Delhi","3"}});
        corridorStops.put("New Delhi->Kolkata", new String[][]{{"NDLS","New Delhi","9"},{"CNB","Kanpur Central","2"},{"PRYJ","Prayagraj","1"},{"DDU","Pt DD Upadhyaya","3"},{"HWH","Kolkata","9"}});
        corridorStops.put("Kolkata->New Delhi", new String[][]{{"HWH","Kolkata","9"},{"DDU","Pt DD Upadhyaya","2"},{"PRYJ","Prayagraj","4"},{"CNB","Kanpur Central","1"},{"NDLS","New Delhi","9"}});
        corridorStops.put("New Delhi->Varanasi", new String[][]{{"NDLS","New Delhi","16"},{"CNB","Kanpur Central","1"},{"PRYJ","Prayagraj","1"},{"BSB","Varanasi","1"}});
        corridorStops.put("Varanasi->New Delhi", new String[][]{{"BSB","Varanasi","1"},{"PRYJ","Prayagraj","2"},{"CNB","Kanpur Central","1"},{"NDLS","New Delhi","16"}});
        corridorStops.put("New Delhi->Bhopal", new String[][]{{"NDLS","New Delhi","1"},{"AGC","Agra Cantt","2"},{"GWL","Gwalior","1"},{"JHS","Jhansi","1"},{"BPL","Bhopal","1"}});
        corridorStops.put("New Delhi->Chennai", new String[][]{{"NDLS","New Delhi","4"},{"AGC","Agra Cantt","1"},{"JHS","Jhansi","2"},{"BPL","Bhopal","1"},{"NGP","Nagpur","2"},{"BZA","Vijayawada","4"},{"MAS","Chennai","3"}});
        corridorStops.put("New Delhi->Bengaluru", new String[][]{{"NDLS","New Delhi","5"},{"AGC","Agra Cantt","1"},{"BPL","Bhopal","2"},{"NGP","Nagpur","1"},{"HYB","Hyderabad","4"},{"SBC","Bengaluru","1"}});
        corridorStops.put("New Delhi->Goa (Madgaon)", new String[][]{{"NDLS","New Delhi","6"},{"AGC","Agra Cantt","1"},{"JHS","Jhansi","3"},{"BPL","Bhopal","2"},{"PUNE","Pune","1"},{"MAO","Goa (Madgaon)","1"}});
        corridorStops.put("New Delhi->Amritsar", new String[][]{{"NDLS","New Delhi","2"},{"UMB","Ambala Cantt","1"},{"LDH","Ludhiana","2"},{"ASR","Amritsar","1"}});
        corridorStops.put("Amritsar->New Delhi", new String[][]{{"ASR","Amritsar","1"},{"LDH","Ludhiana","1"},{"UMB","Ambala Cantt","2"},{"NDLS","New Delhi","2"}});
        corridorStops.put("New Delhi->Katra", new String[][]{{"NDLS","New Delhi","16"},{"UMB","Ambala Cantt","1"},{"LDH","Ludhiana","1"},{"JAT","Jammu Tawi","2"},{"SVDK","Katra","1"}});
        corridorStops.put("Katra->New Delhi", new String[][]{{"SVDK","Katra","1"},{"JAT","Jammu Tawi","1"},{"LDH","Ludhiana","2"},{"UMB","Ambala Cantt","1"},{"NDLS","New Delhi","16"}});
        corridorStops.put("New Delhi->Jaipur", new String[][]{{"NDLS","New Delhi","7"},{"JP","Jaipur","1"}});
        corridorStops.put("Jaipur->New Delhi", new String[][]{{"JP","Jaipur","1"},{"NDLS","New Delhi","7"}});
        corridorStops.put("Mumbai->Goa (Madgaon)", new String[][]{{"MMCT","Mumbai","5"},{"PUNE","Pune","2"},{"MAO","Goa (Madgaon)","1"}});
        corridorStops.put("Goa (Madgaon)->Mumbai", new String[][]{{"MAO","Goa (Madgaon)","1"},{"PUNE","Pune","3"},{"MMCT","Mumbai","5"}});
        corridorStops.put("Mumbai->Ahmedabad", new String[][]{{"MMCT","Mumbai","2"},{"ST","Surat","1"},{"BRC","Vadodara","2"},{"ADI","Ahmedabad","1"}});
        corridorStops.put("Ahmedabad->Mumbai", new String[][]{{"ADI","Ahmedabad","1"},{"BRC","Vadodara","1"},{"ST","Surat","2"},{"MMCT","Mumbai","2"}});
        corridorStops.put("Kolkata->Chennai", new String[][]{{"HWH","Kolkata","12"},{"BBS","Bhubaneswar","1"},{"BZA","Vijayawada","2"},{"MAS","Chennai","4"}});

        Map<String, String> nameToCode = new HashMap<>();
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT station_name, station_code FROM stations")) {
            while (rs.next()) {
                nameToCode.put(rs.getString(1).toLowerCase(), rs.getString(2));
            }
        }

        String insertRoute = "INSERT INTO train_routes (train_no, stop_seq, station_code, station_name, arrival_time, departure_time, halt_mins, distance_km, platform_no) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)";
        try (PreparedStatement ps = conn.prepareStatement(insertRoute)) {
            for (Object[] t : TRAIN_CATALOG) {
                int trainNo = (Integer) t[0];
                String src = (String) t[2];
                String dst = (String) t[3];
                String dep = (String) t[4];
                String arr = (String) t[5];
                int dist = (Integer) t[7];

                String key = src + "->" + dst;
                String[][] stops = corridorStops.get(key);
                if (stops == null) {
                    String srcCode = nameToCode.getOrDefault(src.toLowerCase(), src.substring(0, Math.min(3, src.length())).toUpperCase());
                    String dstCode = nameToCode.getOrDefault(dst.toLowerCase(), dst.substring(0, Math.min(3, dst.length())).toUpperCase());
                    stops = new String[][]{
                        {srcCode, src, "1"},
                        {"JCT", getMidpointStation(src, dst), "2"},
                        {dstCode, dst, "1"}
                    };
                }

                int n = stops.length;
                for (int i = 0; i < n; i++) {
                    int stopDist = (i == 0) ? 0 : (i == n - 1 ? dist : (dist * i) / (n - 1));
                    String arrTime = (i == 0) ? "Origin" : (i == n - 1 ? arr : estimateStopTime(dep, i, n));
                    String depTime = (i == n - 1) ? "Terminates" : (i == 0 ? dep : addMinutesLabel(arrTime, 4));
                    int halt = (i == 0 || i == n - 1) ? 0 : (i % 2 == 0 ? 5 : 3);
                    int plat = Integer.parseInt(stops[i][2]);

                    ps.setInt(1, trainNo);
                    ps.setInt(2, i + 1);
                    ps.setString(3, stops[i][0]);
                    ps.setString(4, stops[i][1]);
                    ps.setString(5, arrTime);
                    ps.setString(6, depTime);
                    ps.setInt(7, halt);
                    ps.setInt(8, stopDist);
                    ps.setInt(9, plat);
                    ps.addBatch();
                }
            }
            ps.executeBatch();
        }
    }

    private static String getMidpointStation(String src, String dst) {
        if (src.equalsIgnoreCase("New Delhi") || dst.equalsIgnoreCase("New Delhi")) {
            if (src.contains("Lucknow") || dst.contains("Lucknow") || src.contains("Patna") || dst.contains("Patna")) return "Kanpur Central";
            if (src.contains("Mumbai") || dst.contains("Mumbai") || src.contains("Ahmedabad") || dst.contains("Ahmedabad")) return "Kota Jn";
            if (src.contains("Hyderabad") || dst.contains("Hyderabad") || src.contains("Kochi") || dst.contains("Kochi")) return "Nagpur Jn";
            if (src.contains("Dehradun") || dst.contains("Dehradun")) return "Haridwar Jn";
            if (src.contains("Guwahati") || dst.contains("Guwahati")) return "Pt DD Upadhyaya";
            return "Ambala Cantt";
        }
        if (src.contains("Mumbai") && dst.contains("Pune")) return "Lonavala";
        if (src.contains("Pune") && dst.contains("Mumbai")) return "Lonavala";
        if (src.contains("Chennai") && dst.contains("Bengaluru")) return "Katpadi Jn";
        if (src.contains("Bengaluru") && dst.contains("Chennai")) return "Katpadi Jn";
        if (src.contains("Hyderabad") && dst.contains("Bengaluru")) return "Kurnool City";
        return "Central Junction";
    }

    private static String estimateStopTime(String baseDep, int idx, int total) {
        try {
            String[] parts = baseDep.split("[: ]");
            int hr = Integer.parseInt(parts[0]);
            int min = Integer.parseInt(parts[1]);
            boolean pm = parts[2].equalsIgnoreCase("PM");
            if (pm && hr != 12) hr += 12;
            if (!pm && hr == 12) hr = 0;

            int totalMin = (hr * 60 + min + idx * 145) % (24 * 60);
            int nh = totalMin / 60;
            int nm = totalMin % 60;
            String ampm = nh >= 12 ? "PM" : "AM";
            int dispH = nh % 12;
            if (dispH == 0) dispH = 12;
            return String.format("%02d:%02d %s", dispH, nm, ampm);
        } catch (Exception e) {
            return "Enroute";
        }
    }

    private static String addMinutesLabel(String timeStr, int addMins) {
        try {
            String[] parts = timeStr.split("[: ]");
            int hr = Integer.parseInt(parts[0]);
            int min = Integer.parseInt(parts[1]);
            boolean pm = parts[2].equalsIgnoreCase("PM");
            if (pm && hr != 12) hr += 12;
            if (!pm && hr == 12) hr = 0;
            int totalMin = (hr * 60 + min + addMins) % (24 * 60);
            int nh = totalMin / 60;
            int nm = totalMin % 60;
            String ampm = nh >= 12 ? "PM" : "AM";
            int dispH = nh % 12;
            if (dispH == 0) dispH = 12;
            return String.format("%02d:%02d %s", dispH, nm, ampm);
        } catch (Exception e) {
            return timeStr;
        }
    }

    private static void seedBookingsIfEmpty(Connection conn) throws SQLException {
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM bookings")) {
            if (rs.next() && rs.getInt(1) > 0) return;
        }

        Object[][] sampleBookings = {
            {"PNR4829103", 22436, "3AC", 2, "Aarav Sharma (28/M) [B1-14] | Meera Sharma (26/F) [B1-15]", 2982.00, "CONFIRMED", "2026-12-14", "GENERAL", "Veg Meal", "9876543210", "aarav@mail.in", "2026-12-09 10:15", 0.0},
            {"PNR7391042", 12951, "2AC", 2, "Rohan Verma (64/M) [A1-07] | Kavita Verma (61/F) [A1-08]", 4452.00, "CONFIRMED", "2026-12-15", "SENIOR", "Veg Meal", "9811223344", "rohan.v@mail.in", "2026-12-09 14:30", 0.0},
            {"PNR5192837", 12011, "1AC", 1, "Vikram Mehta (35/M) [H1-04]", 1522.50, "CONFIRMED", "2026-12-12", "GENERAL", "None", "9988776655", "vikram@mail.in", "2026-12-09 18:10", 0.0},
            {"PNR6648201", 20901, "3AC", 3, "Priya Nair (31/F) [B1-21] | Kabir Nair (9/M) [B1-22] | Arjun Nair (34/M) [B1-23]", 2992.50, "CONFIRMED", "2026-12-16", "GENERAL", "Jain Meal", "9123456780", "priya.n@mail.in", "2026-12-10 08:20", 0.0},
            {"PNR8821045", 22223, "2AC", 2, "Siddharth Joshi (29/M) [A1-11] | Ananya Rao (27/F) [A1-12]", 4153.80, "CONFIRMED", "2026-12-18", "TATKAL", "Non-Veg Meal", "9765432109", "sid.j@mail.in", "2026-12-10 09:45", 0.0},
            {"PNR3319402", 12301, "SL", 2, "Deepak Gupta (42/M) [S4-31] | Sunita Gupta (39/F) [S4-32]", 2205.00, "CANCELLED", "2026-12-13", "GENERAL", "None", "9820112233", "deepak@mail.in", "2026-12-08 16:40", 1874.25},
            {"PNR9041288", 12627, "3AC", 1, "Neha Kulkarni (24/F) [B1-05]", 2152.50, "CONFIRMED", "2026-12-19", "LADIES", "Veg Meal", "9445566778", "neha.k@mail.in", "2026-12-10 11:05", 0.0}
        };

        String sql = "INSERT INTO bookings (pnr, train_no, coach_type, passenger_count, passenger_summary, total_fare, status, " +
                     "journey_date, quota, meal_preference, contact_phone, contact_email, booked_at, refund_amount) " +
                     "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";
        String passSql = "INSERT INTO passengers (pnr, name, age, gender, berth_pref, assigned_seat, fare) VALUES (?, ?, ?, ?, ?, ?, ?)";

        try (PreparedStatement ps = conn.prepareStatement(sql);
             PreparedStatement pps = conn.prepareStatement(passSql)) {
            for (Object[] b : sampleBookings) {
                ps.setString(1, (String) b[0]);
                ps.setInt(2, (Integer) b[1]);
                ps.setString(3, (String) b[2]);
                ps.setInt(4, (Integer) b[3]);
                ps.setString(5, (String) b[4]);
                ps.setDouble(6, (Double) b[5]);
                ps.setString(7, (String) b[6]);
                ps.setString(8, (String) b[7]);
                ps.setString(9, (String) b[8]);
                ps.setString(10, (String) b[9]);
                ps.setString(11, (String) b[10]);
                ps.setString(12, (String) b[11]);
                ps.setString(13, (String) b[12]);
                ps.setDouble(14, (Double) b[13]);
                ps.addBatch();

                String pnr = (String) b[0];
                int count = (Integer) b[3];
                double perFare = Math.round((((Double) b[5]) / count) * 100.0) / 100.0;
                String[] pax = ((String) b[4]).split(" \\| ");
                for (String p : pax) {
                    // Format: "Name (Age/G) [Seat]"
                    String name = p.substring(0, p.indexOf(" (")).trim();
                    String ageGender = p.substring(p.indexOf("(") + 1, p.indexOf(")"));
                    int age = Integer.parseInt(ageGender.split("/")[0]);
                    String g = ageGender.split("/")[1].equals("M") ? "Male" : "Female";
                    String seat = p.substring(p.indexOf("[") + 1, p.indexOf("]"));

                    pps.setString(1, pnr);
                    pps.setString(2, name);
                    pps.setInt(3, age);
                    pps.setString(4, g);
                    pps.setString(5, "Lower");
                    pps.setString(6, seat);
                    pps.setDouble(7, perFare);
                    pps.addBatch();
                }
            }
            ps.executeBatch();
            pps.executeBatch();
        }
    }

    private static void seedReviewsIfEmpty(Connection conn) throws SQLException {
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM train_reviews")) {
            if (rs.next() && rs.getInt(1) > 0) return;
        }

        Object[][] reviews = {
            {22436, "Aarav S.", 5, "Super smooth ride, spotless coaches and right on time at Varanasi!", "2026-12-05"},
            {22436, "Sneha P.", 5, "Executive catering and Wi-Fi speed were fantastic throughout.", "2026-12-07"},
            {12951, "Rohan V.", 5, "Best overnight train to Mumbai. Clean bedding and punctual arrival.", "2026-12-06"},
            {12011, "Vikram M.", 5, "Breakfast service in Shatabdi is unbeatable, arrived 5 mins early!", "2026-12-08"},
            {22223, "Ananya R.", 5, "Vistadome views along Konkan railway route were breathtaking.", "2026-12-04"},
            {12123, "Karan D.", 5, "Iconic Deccan Queen! Fast Pune commute with great onboard snacks.", "2026-12-02"},
            {12301, "Debashish M.", 4, "Comfortable 2AC journey, hot dinner served cleanly.", "2026-12-03"},
            {22477, "Pooja K.", 5, "Reached Katra fresh in 8 hours flat. Very convenient timings.", "2026-12-09"}
        };

        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO train_reviews (train_no, reviewer_name, rating, comment, created_at) VALUES (?, ?, ?, ?, ?)")) {
            for (Object[] r : reviews) {
                ps.setInt(1, (Integer) r[0]);
                ps.setString(2, (String) r[1]);
                ps.setInt(3, (Integer) r[2]);
                ps.setString(4, (String) r[3]);
                ps.setString(5, (String) r[4]);
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }
}
