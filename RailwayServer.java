import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.*;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.sql.*;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.*;
import java.util.stream.Collectors;

/**
 * PLATFORMLY Pure-Java Backend Server (JDK HttpServer + SQLite JDBC).
 * Zero external frameworks — only Java SE and sqlite.jar.
 */
public class RailwayServer {

    private static final String DB_URL = "jdbc:sqlite:railway.db";

    // Collections Framework & Concurrency
    private static final Map<String, Ticket> pnrCache = new ConcurrentHashMap<>();
    private static final Set<String> generatedPnrs = Collections.synchronizedSet(new HashSet<>());
    private static final Queue<String> waitingListQueue = new ConcurrentLinkedQueue<>();
    private static final ExecutorService bookingExecutor = Executors.newFixedThreadPool(8);

    public static void main(String[] args) throws Exception {
        DatabaseSeeder.initAndSeed(DB_URL);
        loadCacheFromDB();

        int port = 8080;
        HttpServer server = HttpServer.create(new InetSocketAddress(port), 0);
        server.setExecutor(bookingExecutor);

        // Serve Frontend
        server.createContext("/", exchange -> {
            if (!"/".equals(exchange.getRequestURI().getPath())) {
                sendJson(exchange, 404, "{\"success\":false,\"message\":\"Endpoint not found\"}");
                return;
            }
            byte[] html = Files.readAllBytes(Paths.get("index.html"));
            exchange.getResponseHeaders().set("Content-Type", "text/html; charset=UTF-8");
            exchange.sendResponseHeaders(200, html.length);
            try (OutputStream os = exchange.getResponseBody()) { os.write(html); }
        });

        // 1. Stations Directory & Autocomplete
        server.createContext("/api/stations", exchange -> {
            List<Station> stations = fetchAllStations();
            StringBuilder json = new StringBuilder("[");
            for (int i = 0; i < stations.size(); i++) {
                Station s = stations.get(i);
                json.append(String.format(
                    "{\"code\":\"%s\",\"name\":\"%s\",\"state\":\"%s\",\"zone\":\"%s\",\"platforms\":%d,\"category\":\"%s\"}",
                    escapeJson(s.code), escapeJson(s.name), escapeJson(s.state),
                    escapeJson(s.zone), s.platforms, escapeJson(s.category)
                ));
                if (i < stations.size() - 1) json.append(",");
            }
            json.append("]");
            sendJson(exchange, 200, json.toString());
        });

        // 2. Search & Filter Trains (supports route stops, train type, pantry, sorting)
        server.createContext("/api/trains", exchange -> {
            Map<String, String> params = parseQuery(exchange.getRequestURI().getQuery());
            String src = params.getOrDefault("source", "").trim().toLowerCase();
            String dst = params.getOrDefault("destination", "").trim().toLowerCase();
            String type = params.getOrDefault("type", "ALL").trim();
            String pantryOnly = params.getOrDefault("pantry", "false").trim();
            String includeVia = params.getOrDefault("via", "true").trim();
            String sort = params.getOrDefault("sort", "trainNo").trim();

            Set<Integer> viaMatchTrains = new HashSet<>();
            if ("true".equalsIgnoreCase(includeVia) && (!src.isEmpty() || !dst.isEmpty())) {
                viaMatchTrains = findTrainsMatchingRouteStops(src, dst);
            }

            List<Train> allTrains = fetchAllTrains();
            final Set<Integer> finalViaMatches = viaMatchTrains;

            List<Train> filtered = allTrains.stream()
                .filter(t -> {
                    boolean directMatch = (src.isEmpty() || t.source.toLowerCase().contains(src))
                                       && (dst.isEmpty() || t.destination.toLowerCase().contains(dst));
                    boolean viaMatch = finalViaMatches.contains(t.trainNo);
                    return directMatch || viaMatch;
                })
                .filter(t -> "ALL".equalsIgnoreCase(type) || t.trainType.equalsIgnoreCase(type))
                .filter(t -> !"true".equalsIgnoreCase(pantryOnly) || t.pantry == 1)
                .collect(Collectors.toList());

            Comparator<Train> cmp = switch (sort) {
                case "fareAsc" -> Comparator.comparingDouble(t -> t.fareSL);
                case "fareDesc" -> Comparator.comparingDouble((Train t) -> t.fare1AC).reversed();
                case "rating" -> Comparator.comparingDouble((Train t) -> t.rating).reversed();
                case "distance" -> Comparator.comparingInt(t -> t.distanceKm);
                default -> Comparator.comparingInt(t -> t.trainNo);
            };
            filtered.sort(cmp);

            StringBuilder json = new StringBuilder("[");
            for (int i = 0; i < filtered.size(); i++) {
                json.append(trainToJson(filtered.get(i)));
                if (i < filtered.size() - 1) json.append(",");
            }
            json.append("]");
            sendJson(exchange, 200, json.toString());
        });

        // 3. Train Route & Timetable
        server.createContext("/api/train/route", exchange -> {
            Map<String, String> params = parseQuery(exchange.getRequestURI().getQuery());
            try {
                int trainNo = Integer.parseInt(params.getOrDefault("trainNo", "0").trim());
                Train train = fetchTrainByNo(trainNo);
                if (train == null) {
                    sendJson(exchange, 404, "{\"success\":false,\"message\":\"Train not found\"}");
                    return;
                }
                List<RouteStop> stops = fetchRouteStops(trainNo);
                StringBuilder json = new StringBuilder();
                json.append("{\"success\":true,\"train\":").append(trainToJson(train)).append(",\"stops\":[");
                for (int i = 0; i < stops.size(); i++) {
                    RouteStop st = stops.get(i);
                    json.append(String.format(
                        "{\"seq\":%d,\"code\":\"%s\",\"name\":\"%s\",\"arrival\":\"%s\",\"departure\":\"%s\",\"halt\":%d,\"distance\":%d,\"platform\":%d}",
                        st.stopSeq, escapeJson(st.stationCode), escapeJson(st.stationName),
                        escapeJson(st.arrivalTime), escapeJson(st.departureTime),
                        st.haltMins, st.distanceKm, st.platformNo
                    ));
                    if (i < stops.size() - 1) json.append(",");
                }
                json.append("]}");
                sendJson(exchange, 200, json.toString());
            } catch (NumberFormatException e) {
                sendJson(exchange, 400, "{\"success\":false,\"message\":\"Invalid train number\"}");
            } catch (SQLException e) {
                sendJson(exchange, 500, "{\"success\":false,\"message\":\"Database error: " + escapeJson(e.getMessage()) + "\"}");
            }
        });

        // 4. Interactive Seat Map Availability
        server.createContext("/api/train/seats", exchange -> {
            Map<String, String> params = parseQuery(exchange.getRequestURI().getQuery());
            try {
                int trainNo = Integer.parseInt(params.getOrDefault("trainNo", "0").trim());
                String coach = params.getOrDefault("coach", "3AC").trim().toUpperCase();
                Train train = fetchTrainByNo(trainNo);
                if (train == null) {
                    sendJson(exchange, 404, "{\"success\":false,\"message\":\"Train not found\"}");
                    return;
                }
                CoachType ct = CoachType.fromCode(coach);
                int available = train.getSeatsForCoach(ct.code);
                int capacity = Math.max(ct.capacity, available);
                Set<String> occupied = getOccupiedSeatLabels(trainNo, ct, capacity, available);

                StringBuilder json = new StringBuilder();
                json.append(String.format("{\"success\":true,\"trainNo\":%d,\"coach\":\"%s\",\"prefix\":\"%s\",\"capacity\":%d,\"available\":%d,\"occupied\":[",
                        trainNo, ct.code, ct.coachPrefix, capacity, available));
                int idx = 0;
                for (String s : occupied) {
                    if (idx++ > 0) json.append(",");
                    json.append("\"").append(escapeJson(s)).append("\"");
                }
                json.append("]}");
                sendJson(exchange, 200, json.toString());
            } catch (Exception e) {
                sendJson(exchange, 400, "{\"success\":false,\"message\":\"Invalid parameters\"}");
            }
        });

        // 5. Multi-Passenger Ticket Booking
        server.createContext("/api/book", exchange -> {
            if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
                sendJson(exchange, 405, "{\"success\":false,\"message\":\"Method not allowed\"}");
                return;
            }
            Map<String, String> form = parseFormBody(exchange);
            try {
                int trainNo = Integer.parseInt(form.getOrDefault("trainNo", "0").trim());
                String coach = form.getOrDefault("coach", "3AC").trim().toUpperCase();
                String journeyDate = form.getOrDefault("journeyDate", "").trim();
                String quotaStr = form.getOrDefault("quota", "GENERAL").trim();
                String meal = form.getOrDefault("meal", "None").trim();
                String phone = form.getOrDefault("contactPhone", "").trim();
                String email = form.getOrDefault("contactEmail", "").trim();
                String selectedSeatsRaw = form.getOrDefault("selectedSeats", "").trim();
                String rawPassengers = form.getOrDefault("passengers", "");

                List<String> requestedSeats = new ArrayList<>();
                if (!selectedSeatsRaw.isEmpty()) {
                    for (String s : selectedSeatsRaw.split(",")) {
                        if (!s.trim().isEmpty()) requestedSeats.add(s.trim());
                    }
                }

                List<Passenger> passengerList = new ArrayList<>();
                for (String entry : rawPassengers.split(";")) {
                    if (entry.trim().isEmpty()) continue;
                    String[] parts = entry.split("\\|");
                    String pName = parts[0].trim();
                    int pAge = Integer.parseInt(parts[1].trim());
                    String pGender = parts.length > 2 ? parts[2].trim() : "Other";
                    String berthPref = parts.length > 3 ? parts[3].trim() : "No Preference";
                    passengerList.add(new Passenger(pName, pAge, pGender, berthPref));
                }

                if (passengerList.isEmpty()) throw new IllegalArgumentException("Add at least one passenger!");
                if (passengerList.size() > 6) throw new IllegalArgumentException("Maximum 6 passengers allowed per PNR.");

                Ticket ticket = bookGroupTicketSynchronized(
                        trainNo, passengerList, coach, journeyDate,
                        QuotaType.fromCode(quotaStr), meal, phone, email, requestedSeats);

                sendJson(exchange, 200, ticketToJson(ticket, true));
            } catch (SeatNotAvailableException e) {
                sendJson(exchange, 400, "{\"success\":false,\"message\":\"" + escapeJson(e.getMessage()) + "\"}");
            } catch (IllegalArgumentException e) {
                sendJson(exchange, 400, "{\"success\":false,\"message\":\"" + escapeJson(e.getMessage()) + "\"}");
            } catch (Exception e) {
                sendJson(exchange, 500, "{\"success\":false,\"message\":\"Booking Error: " + escapeJson(e.getMessage()) + "\"}");
            }
        });

        // 6. Check PNR Status
        server.createContext("/api/pnr", exchange -> {
            Map<String, String> params = parseQuery(exchange.getRequestURI().getQuery());
            String pnr = params.getOrDefault("pnr", "").trim().toUpperCase();
            try {
                Ticket t = getTicketByPNR(pnr);
                enrichTicketWithTrainAndPassengers(t);
                sendJson(exchange, 200, ticketToJson(t, true));
            } catch (InvalidPNRException e) {
                sendJson(exchange, 404, "{\"success\":false,\"message\":\"" + escapeJson(e.getMessage()) + "\"}");
            }
        });

        // 7. All Bookings Ledger (SQLite-backed)
        server.createContext("/api/bookings", exchange -> {
            List<Ticket> bookings = fetchAllBookingsFromDB();
            StringBuilder json = new StringBuilder("[");
            for (int i = 0; i < bookings.size(); i++) {
                json.append(ticketToJson(bookings.get(i), false));
                if (i < bookings.size() - 1) json.append(",");
            }
            json.append("]");
            sendJson(exchange, 200, json.toString());
        });

        // 8. Cancel Ticket & Restore Seats
        server.createContext("/api/cancel", exchange -> {
            if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
                sendJson(exchange, 405, "{\"success\":false,\"message\":\"Method not allowed\"}");
                return;
            }
            Map<String, String> form = parseFormBody(exchange);
            String pnr = form.getOrDefault("pnr", "").trim().toUpperCase();
            try {
                double refund = cancelTicketTransaction(pnr);
                sendJson(exchange, 200, String.format(Locale.US,
                        "{\"success\":true,\"refund\":%.2f,\"message\":\"Ticket %s Cancelled! All seats restored. Instant Refund: ₹%.2f (85%% of fare).\"}",
                        refund, escapeJson(pnr), refund));
            } catch (Exception e) {
                sendJson(exchange, 400, "{\"success\":false,\"message\":\"" + escapeJson(e.getMessage()) + "\"}");
            }
        });

        // 9. Live Railway Analytics & Stats
        server.createContext("/api/stats", exchange -> {
            sendJson(exchange, 200, buildLiveStatsJson());
        });

        // 10. Admin CSV Export
        server.createContext("/api/admin/export", exchange -> {
            exportBookingsToCSV("confirmed_chart.csv");
            double totalRevenue = pnrCache.values().stream()
                    .filter(t -> "CONFIRMED".equals(t.status))
                    .mapToDouble(t -> t.totalFare)
                    .sum();
            int totalPassengers = pnrCache.values().stream()
                    .filter(t -> "CONFIRMED".equals(t.status))
                    .mapToInt(t -> t.passengerCount)
                    .sum();
            String resp = String.format(Locale.US,
                    "{\"success\":true,\"confirmedPassengers\":%d,\"totalRevenue\":%.2f,\"csvFile\":\"confirmed_chart.csv\"}",
                    totalPassengers, totalRevenue);
            sendJson(exchange, 200, resp);
        });

        // 11. Admin Add New Train to SQLite
        server.createContext("/api/admin/add-train", exchange -> {
            if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
                sendJson(exchange, 405, "{\"success\":false,\"message\":\"Method not allowed\"}");
                return;
            }
            Map<String, String> form = parseFormBody(exchange);
            try {
                int trainNo = Integer.parseInt(form.get("trainNo").trim());
                String trainName = form.get("trainName").trim();
                String source = form.get("source").trim();
                String destination = form.get("destination").trim();
                String depTime = form.getOrDefault("departureTime", "08:00 AM").trim();
                String arrTime = form.getOrDefault("arrivalTime", "04:00 PM").trim();
                String duration = form.getOrDefault("duration", "8h 00m").trim();
                int distanceKm = Integer.parseInt(form.getOrDefault("distanceKm", "500").trim());
                String trainType = form.getOrDefault("trainType", "Superfast").trim();
                String runningDays = form.getOrDefault("runningDays", "Daily").trim();
                int pantry = "1".equals(form.getOrDefault("pantry", "1")) ? 1 : 0;
                int s1 = Integer.parseInt(form.getOrDefault("seats1AC", "10").trim());
                int s2 = Integer.parseInt(form.getOrDefault("seats2AC", "20").trim());
                int s3 = Integer.parseInt(form.getOrDefault("seats3AC", "36").trim());
                int sl = Integer.parseInt(form.getOrDefault("seatsSL", "48").trim());
                double f1 = Double.parseDouble(form.getOrDefault("fare1AC", "2500").trim());
                double f2 = Double.parseDouble(form.getOrDefault("fare2AC", "1750").trim());
                double f3 = Double.parseDouble(form.getOrDefault("fare3AC", "1250").trim());
                double fsl = Double.parseDouble(form.getOrDefault("fareSL", "650").trim());

                addTrainToDB(trainNo, trainName, source, destination, depTime, arrTime, duration,
                        distanceKm, trainType, runningDays, pantry, s1, s2, s3, sl, f1, f2, f3, fsl);

                sendJson(exchange, 200, "{\"success\":true,\"message\":\"Train " + trainNo + " added to SQLite database!\"}");
            } catch (Exception e) {
                sendJson(exchange, 400, "{\"success\":false,\"message\":\"" + escapeJson(e.getMessage()) + "\"}");
            }
        });

        // 12. Train Passenger Reviews (GET & POST)
        server.createContext("/api/reviews", exchange -> {
            if ("POST".equalsIgnoreCase(exchange.getRequestMethod())) {
                Map<String, String> form = parseFormBody(exchange);
                try {
                    int trainNo = Integer.parseInt(form.get("trainNo").trim());
                    String reviewer = form.getOrDefault("reviewerName", "Passenger").trim();
                    int rating = Math.max(1, Math.min(5, Integer.parseInt(form.getOrDefault("rating", "5").trim())));
                    String comment = form.getOrDefault("comment", "").trim();
                    if (comment.isEmpty()) throw new IllegalArgumentException("Comment cannot be empty.");
                    addReviewToDB(trainNo, reviewer, rating, comment);
                    sendJson(exchange, 200, "{\"success\":true,\"message\":\"Review submitted!\"}");
                } catch (Exception e) {
                    sendJson(exchange, 400, "{\"success\":false,\"message\":\"" + escapeJson(e.getMessage()) + "\"}");
                }
                return;
            }
            Map<String, String> params = parseQuery(exchange.getRequestURI().getQuery());
            int trainNo = Integer.parseInt(params.getOrDefault("trainNo", "0").trim());
            List<TrainReview> reviews = fetchReviews(trainNo);
            StringBuilder json = new StringBuilder("[");
            for (int i = 0; i < reviews.size(); i++) {
                TrainReview r = reviews.get(i);
                json.append(String.format(
                    "{\"id\":%d,\"trainNo\":%d,\"reviewerName\":\"%s\",\"rating\":%d,\"comment\":\"%s\",\"createdAt\":\"%s\"}",
                    r.id, r.trainNo, escapeJson(r.reviewerName), r.rating, escapeJson(r.comment), escapeJson(r.createdAt)
                ));
                if (i < reviews.size() - 1) json.append(",");
            }
            json.append("]");
            sendJson(exchange, 200, json.toString());
        });

        server.start();
        System.out.println("=================================================================");
        System.out.println(" PLATFORMLY Pure-Java Railway Server Running: http://localhost:" + port);
        System.out.println(" Backend: Java 100% (HttpServer + SQLite JDBC) | DB: railway.db");
        System.out.println("=================================================================");
    }

    // ================= SYNCHRONIZED BOOKING & CANCELLATION TRANSACTIONS =================

    private static synchronized Ticket bookGroupTicketSynchronized(
            int trainNo, List<Passenger> passengers, String coach, String journeyDate,
            QuotaType quota, String mealPref, String phone, String email, List<String> requestedSeats)
            throws SQLException, SeatNotAvailableException {

        try (Connection conn = DriverManager.getConnection(DB_URL)) {
            conn.setAutoCommit(false);
            try {
                Train train = fetchTrainByNo(conn, trainNo);
                if (train == null) throw new SeatNotAvailableException("Train " + trainNo + " not found!");

                CoachType coachEnum = CoachType.fromCode(coach);
                int neededSeats = passengers.size();
                int availableSeats = train.getSeatsForCoach(coachEnum.code);

                if (availableSeats < neededSeats) {
                    passengers.forEach(p -> waitingListQueue.offer(p.name));
                    throw new SeatNotAvailableException("Only " + availableSeats + " seats left in " + coachEnum.code + " (requested " + neededSeats + ").");
                }

                double baseFare = train.getFareForCoach(coachEnum.code);
                double mealAddonPerPax = switch (mealPref) {
                    case "Veg Meal", "Jain Meal" -> 150.0;
                    case "Non-Veg Meal" -> 180.0;
                    default -> 0.0;
                };

                Set<String> alreadyOccupied = getOccupiedSeatLabels(conn, trainNo, coachEnum, Math.max(coachEnum.capacity, availableSeats), availableSeats);
                List<String> autoPool = new ArrayList<>();
                for (int s = 1; s <= Math.max(coachEnum.capacity, availableSeats); s++) {
                    String label = coachEnum.coachPrefix + "-" + String.format("%02d", s);
                    if (!alreadyOccupied.contains(label)) autoPool.add(label);
                }

                String pnr = generateUniquePNR();
                double groupTotalFare = 0.0;
                StringBuilder summaryBuilder = new StringBuilder();
                int autoIdx = 0;

                for (int i = 0; i < passengers.size(); i++) {
                    Passenger p = passengers.get(i);
                    double pFare = train.calculatePassengerFare(baseFare, p.age, quota);
                    if (mealAddonPerPax > 0) {
                        pFare += Math.round((mealAddonPerPax * 1.05) * 100.0) / 100.0;
                    }
                    p.individualFare = Math.round(pFare * 100.0) / 100.0;
                    groupTotalFare += p.individualFare;

                    String chosenSeat = null;
                    if (i < requestedSeats.size()) {
                        String req = requestedSeats.get(i);
                        if (!alreadyOccupied.contains(req)) {
                            chosenSeat = req;
                            autoPool.remove(req);
                        }
                    }
                    if (chosenSeat == null) {
                        while (autoIdx < autoPool.size() && alreadyOccupied.contains(autoPool.get(autoIdx))) {
                            autoIdx++;
                        }
                        chosenSeat = (autoIdx < autoPool.size())
                                ? autoPool.get(autoIdx++)
                                : coachEnum.coachPrefix + "-" + (100 - availableSeats + i + 1);
                    }
                    alreadyOccupied.add(chosenSeat);
                    p.assignedSeat = chosenSeat;

                    if (i > 0) summaryBuilder.append(" | ");
                    String gChar = p.gender.isEmpty() ? "O" : p.gender.substring(0, 1).toUpperCase();
                    summaryBuilder.append(String.format("%s (%d/%s) [%s]", p.name, p.age, gChar, p.assignedSeat));
                }
                groupTotalFare = Math.round(groupTotalFare * 100.0) / 100.0;

                // 1. Deduct booked seats atomically
                String colName = getSeatColumnName(coachEnum.code);
                try (PreparedStatement updatePs = conn.prepareStatement(
                        "UPDATE trains SET " + colName + " = " + colName + " - ? WHERE train_no = ?")) {
                    updatePs.setInt(1, neededSeats);
                    updatePs.setInt(2, trainNo);
                    updatePs.executeUpdate();
                }

                String bookedAt = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"));
                String finalDate = journeyDate.isEmpty() ? LocalDateTime.now().format(DateTimeFormatter.ISO_LOCAL_DATE) : journeyDate;

                // 2. Insert booking record
                try (PreparedStatement insertPs = conn.prepareStatement(
                        "INSERT INTO bookings (pnr, train_no, coach_type, passenger_count, passenger_summary, total_fare, status, " +
                        "journey_date, quota, meal_preference, contact_phone, contact_email, booked_at, refund_amount) " +
                        "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0.0)")) {
                    insertPs.setString(1, pnr);
                    insertPs.setInt(2, trainNo);
                    insertPs.setString(3, coachEnum.code);
                    insertPs.setInt(4, neededSeats);
                    insertPs.setString(5, summaryBuilder.toString());
                    insertPs.setDouble(6, groupTotalFare);
                    insertPs.setString(7, "CONFIRMED");
                    insertPs.setString(8, finalDate);
                    insertPs.setString(9, quota.code);
                    insertPs.setString(10, mealPref);
                    insertPs.setString(11, phone);
                    insertPs.setString(12, email);
                    insertPs.setString(13, bookedAt);
                    insertPs.executeUpdate();
                }

                // 3. Insert normalized passenger rows
                try (PreparedStatement pps = conn.prepareStatement(
                        "INSERT INTO passengers (pnr, name, age, gender, berth_pref, assigned_seat, fare) VALUES (?, ?, ?, ?, ?, ?, ?)")) {
                    for (Passenger p : passengers) {
                        pps.setString(1, pnr);
                        pps.setString(2, p.name);
                        pps.setInt(3, p.age);
                        pps.setString(4, p.gender);
                        pps.setString(5, p.berthPreference);
                        pps.setString(6, p.assignedSeat);
                        pps.setDouble(7, p.individualFare);
                        pps.addBatch();
                    }
                    pps.executeBatch();
                }

                conn.commit();

                Ticket ticket = new Ticket(pnr, trainNo, coachEnum.code, neededSeats, summaryBuilder.toString(),
                        groupTotalFare, "CONFIRMED", finalDate, quota.code, mealPref, phone, email, bookedAt, 0.0);
                ticket.trainName = train.trainName;
                ticket.source = train.source;
                ticket.destination = train.destination;
                ticket.departureTime = train.departureTime;
                ticket.arrivalTime = train.arrivalTime;
                ticket.passengerDetails = passengers;

                pnrCache.put(pnr, ticket);
                try { exportBookingsToCSV("confirmed_chart.csv"); } catch (IOException ignored) {}
                return ticket;
            } catch (SeatNotAvailableException | SQLException ex) {
                conn.rollback();
                throw ex;
            }
        }
    }

    private static synchronized double cancelTicketTransaction(String pnr) throws Exception {
        Ticket ticket = getTicketByPNR(pnr);
        if ("CANCELLED".equalsIgnoreCase(ticket.status)) {
            throw new Exception("Ticket " + pnr + " is already cancelled!");
        }
        double refund = Math.round((ticket.totalFare * 0.85) * 100.0) / 100.0;

        try (Connection conn = DriverManager.getConnection(DB_URL)) {
            conn.setAutoCommit(false);
            try {
                try (PreparedStatement ps1 = conn.prepareStatement(
                        "UPDATE bookings SET status = 'CANCELLED', refund_amount = ? WHERE pnr = ?")) {
                    ps1.setDouble(1, refund);
                    ps1.setString(2, pnr);
                    ps1.executeUpdate();
                }

                String colName = getSeatColumnName(ticket.coachType);
                try (PreparedStatement ps2 = conn.prepareStatement(
                        "UPDATE trains SET " + colName + " = " + colName + " + ? WHERE train_no = ?")) {
                    ps2.setInt(1, ticket.passengerCount);
                    ps2.setInt(2, ticket.trainNo);
                    ps2.executeUpdate();
                }

                conn.commit();
                ticket.status = "CANCELLED";
                ticket.refundAmount = refund;
                pnrCache.put(pnr, ticket);
                try { exportBookingsToCSV("confirmed_chart.csv"); } catch (IOException ignored) {}
                return refund;
            } catch (Exception e) {
                conn.rollback();
                throw e;
            }
        }
    }

    // ================= DATABASE QUERIES & HELPERS =================

    private static List<Station> fetchAllStations() {
        List<Station> list = new ArrayList<>();
        try (Connection conn = DriverManager.getConnection(DB_URL);
             Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery("SELECT * FROM stations ORDER BY station_name ASC")) {
            while (rs.next()) {
                list.add(new Station(
                    rs.getString("station_code"), rs.getString("station_name"),
                    rs.getString("state"), rs.getString("zone"),
                    rs.getInt("platforms"), rs.getString("category")
                ));
            }
        } catch (SQLException e) { e.printStackTrace(); }
        return list;
    }

    private static Set<Integer> findTrainsMatchingRouteStops(String src, String dst) {
        Set<Integer> result = new HashSet<>();
        String sql = "SELECT r1.train_no FROM train_routes r1 " +
                     (dst.isEmpty() ? "" : "JOIN train_routes r2 ON r1.train_no = r2.train_no ") +
                     "WHERE 1=1 " +
                     (src.isEmpty() ? "" : "AND (LOWER(r1.station_name) LIKE ? OR LOWER(r1.station_code) LIKE ?) ") +
                     (dst.isEmpty() ? "" : "AND (LOWER(r2.station_name) LIKE ? OR LOWER(r2.station_code) LIKE ?) AND r1.stop_seq < r2.stop_seq");
        try (Connection conn = DriverManager.getConnection(DB_URL);
             PreparedStatement ps = conn.prepareStatement(sql)) {
            int idx = 1;
            if (!src.isEmpty()) {
                ps.setString(idx++, "%" + src + "%");
                ps.setString(idx++, "%" + src + "%");
            }
            if (!dst.isEmpty()) {
                ps.setString(idx++, "%" + dst + "%");
                ps.setString(idx++, "%" + dst + "%");
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) result.add(rs.getInt(1));
            }
        } catch (SQLException e) { e.printStackTrace(); }
        return result;
    }

    private static List<Train> fetchAllTrains() {
        List<Train> list = new ArrayList<>();
        try (Connection conn = DriverManager.getConnection(DB_URL);
             Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery("SELECT * FROM trains")) {
            while (rs.next()) {
                list.add(mapTrain(rs));
            }
        } catch (SQLException e) { e.printStackTrace(); }
        return list;
    }

    private static Train fetchTrainByNo(int trainNo) throws SQLException {
        try (Connection conn = DriverManager.getConnection(DB_URL)) {
            return fetchTrainByNo(conn, trainNo);
        }
    }

    private static Train fetchTrainByNo(Connection conn, int trainNo) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("SELECT * FROM trains WHERE train_no = ?")) {
            ps.setInt(1, trainNo);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) return mapTrain(rs);
            }
        }
        return null;
    }

    private static Train mapTrain(ResultSet rs) throws SQLException {
        return new Train(
            rs.getInt("train_no"), rs.getString("train_name"),
            rs.getString("source"), rs.getString("destination"), rs.getString("departure_time"),
            rs.getString("arrival_time"), rs.getString("duration"), rs.getInt("distance_km"),
            rs.getString("train_type"), rs.getString("running_days"),
            rs.getInt("pantry"), rs.getDouble("rating"),
            rs.getInt("seats_1ac"), rs.getInt("seats_2ac"), rs.getInt("seats_3ac"), rs.getInt("seats_sl"),
            rs.getDouble("fare_1ac"), rs.getDouble("fare_2ac"), rs.getDouble("fare_3ac"), rs.getDouble("fare_sl")
        );
    }

    private static List<RouteStop> fetchRouteStops(int trainNo) throws SQLException {
        List<RouteStop> stops = new ArrayList<>();
        try (Connection conn = DriverManager.getConnection(DB_URL);
             PreparedStatement ps = conn.prepareStatement("SELECT * FROM train_routes WHERE train_no = ? ORDER BY stop_seq ASC")) {
            ps.setInt(1, trainNo);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    stops.add(new RouteStop(
                        rs.getInt("train_no"), rs.getInt("stop_seq"),
                        rs.getString("station_code"), rs.getString("station_name"),
                        rs.getString("arrival_time"), rs.getString("departure_time"),
                        rs.getInt("halt_mins"), rs.getInt("distance_km"), rs.getInt("platform_no")
                    ));
                }
            }
        }
        return stops;
    }

    private static Set<String> getOccupiedSeatLabels(int trainNo, CoachType ct, int capacity, int available) throws SQLException {
        try (Connection conn = DriverManager.getConnection(DB_URL)) {
            return getOccupiedSeatLabels(conn, trainNo, ct, capacity, available);
        }
    }

    private static Set<String> getOccupiedSeatLabels(Connection conn, int trainNo, CoachType ct, int capacity, int available) throws SQLException {
        Set<String> occupied = new LinkedHashSet<>();
        String sql = "SELECT p.assigned_seat FROM passengers p JOIN bookings b ON p.pnr = b.pnr " +
                     "WHERE b.train_no = ? AND b.coach_type = ? AND b.status = 'CONFIRMED'";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, trainNo);
            ps.setString(2, ct.code);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String s = rs.getString(1);
                    if (s != null && !s.isBlank()) {
                        // Normalize single-digit seat labels like H1-4 -> H1-04
                        int dash = s.indexOf('-');
                        if (dash > 0) {
                            String numPart = s.substring(dash + 1);
                            if (numPart.length() == 1) s = s.substring(0, dash + 1) + "0" + numPart;
                        }
                        occupied.add(s);
                    }
                }
            }
        }
        int neededOccupied = Math.max(0, capacity - available);
        int cursor = 1;
        while (occupied.size() < neededOccupied && cursor <= capacity) {
            String candidate = ct.coachPrefix + "-" + String.format("%02d", cursor);
            occupied.add(candidate);
            cursor += 2;
            if (cursor > capacity && occupied.size() < neededOccupied) cursor = 2;
        }
        return occupied;
    }

    private static List<Ticket> fetchAllBookingsFromDB() {
        List<Ticket> list = new ArrayList<>();
        String sql = "SELECT b.*, t.train_name, t.source, t.destination, t.departure_time, t.arrival_time " +
                     "FROM bookings b LEFT JOIN trains t ON b.train_no = t.train_no " +
                     "ORDER BY b.booked_at DESC, b.rowid DESC";
        try (Connection conn = DriverManager.getConnection(DB_URL);
             Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) {
                Ticket t = mapTicket(rs);
                t.trainName = rs.getString("train_name");
                t.source = rs.getString("source");
                t.destination = rs.getString("destination");
                t.departureTime = rs.getString("departure_time");
                t.arrivalTime = rs.getString("arrival_time");
                list.add(t);
            }
        } catch (SQLException e) { e.printStackTrace(); }
        return list;
    }

    private static Ticket getTicketByPNR(String pnr) throws InvalidPNRException {
        if (pnrCache.containsKey(pnr)) return pnrCache.get(pnr);
        try (Connection conn = DriverManager.getConnection(DB_URL);
             PreparedStatement ps = conn.prepareStatement("SELECT * FROM bookings WHERE pnr = ?")) {
            ps.setString(1, pnr);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    Ticket t = mapTicket(rs);
                    pnrCache.put(pnr, t);
                    return t;
                }
            }
        } catch (SQLException ignored) {}
        throw new InvalidPNRException("Invalid PNR Number: " + pnr);
    }

    private static void enrichTicketWithTrainAndPassengers(Ticket t) {
        try (Connection conn = DriverManager.getConnection(DB_URL)) {
            Train tr = fetchTrainByNo(conn, t.trainNo);
            if (tr != null) {
                t.trainName = tr.trainName;
                t.source = tr.source;
                t.destination = tr.destination;
                t.departureTime = tr.departureTime;
                t.arrivalTime = tr.arrivalTime;
            }
            List<Passenger> pax = new ArrayList<>();
            try (PreparedStatement ps = conn.prepareStatement("SELECT * FROM passengers WHERE pnr = ?")) {
                ps.setString(1, t.pnr);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        Passenger p = new Passenger(rs.getString("name"), rs.getInt("age"),
                                rs.getString("gender"), rs.getString("berth_pref"));
                        p.assignedSeat = rs.getString("assigned_seat");
                        p.individualFare = rs.getDouble("fare");
                        pax.add(p);
                    }
                }
            }
            t.passengerDetails = pax;
        } catch (SQLException ignored) {}
    }

    private static Ticket mapTicket(ResultSet rs) throws SQLException {
        return new Ticket(
            rs.getString("pnr"), rs.getInt("train_no"), rs.getString("coach_type"),
            rs.getInt("passenger_count"), rs.getString("passenger_summary"),
            rs.getDouble("total_fare"), rs.getString("status"),
            rs.getString("journey_date"), rs.getString("quota"), rs.getString("meal_preference"),
            rs.getString("contact_phone"), rs.getString("contact_email"),
            rs.getString("booked_at"), rs.getDouble("refund_amount")
        );
    }

    private static void loadCacheFromDB() {
        try (Connection conn = DriverManager.getConnection(DB_URL);
             Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery("SELECT * FROM bookings")) {
            while (rs.next()) {
                Ticket t = mapTicket(rs);
                pnrCache.put(t.pnr, t);
                generatedPnrs.add(t.pnr);
            }
        } catch (SQLException e) { e.printStackTrace(); }
    }

    private static String buildLiveStatsJson() {
        int totalTrains = 0, totalStations = 0, totalStops = 0;
        int confirmedCount = 0, cancelledCount = 0, totalPax = 0;
        double totalRevenue = 0.0, totalRefunds = 0.0;
        Map<String, Double> coachRevenue = new LinkedHashMap<>();
        coachRevenue.put("1AC", 0.0);
        coachRevenue.put("2AC", 0.0);
        coachRevenue.put("3AC", 0.0);
        coachRevenue.put("SL", 0.0);
        Map<String, Integer> typeCounts = new LinkedHashMap<>();

        try (Connection conn = DriverManager.getConnection(DB_URL);
             Statement st = conn.createStatement()) {
            try (ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM trains")) {
                if (rs.next()) totalTrains = rs.getInt(1);
            }
            try (ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM stations")) {
                if (rs.next()) totalStations = rs.getInt(1);
            }
            try (ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM train_routes")) {
                if (rs.next()) totalStops = rs.getInt(1);
            }
            try (ResultSet rs = st.executeQuery("SELECT train_type, COUNT(*) FROM trains GROUP BY train_type")) {
                while (rs.next()) typeCounts.put(rs.getString(1), rs.getInt(2));
            }
            try (ResultSet rs = st.executeQuery("SELECT status, coach_type, passenger_count, total_fare, refund_amount FROM bookings")) {
                while (rs.next()) {
                    String status = rs.getString("status");
                    String coach = rs.getString("coach_type");
                    int pax = rs.getInt("passenger_count");
                    double fare = rs.getDouble("total_fare");
                    double ref = rs.getDouble("refund_amount");
                    if ("CONFIRMED".equalsIgnoreCase(status)) {
                        confirmedCount++;
                        totalPax += pax;
                        totalRevenue += fare;
                        coachRevenue.merge(coach, fare, Double::sum);
                    } else {
                        cancelledCount++;
                        totalRefunds += ref;
                    }
                }
            }
        } catch (SQLException e) { e.printStackTrace(); }

        StringBuilder json = new StringBuilder();
        json.append(String.format(Locale.US,
                "{\"totalTrains\":%d,\"totalStations\":%d,\"totalStops\":%d," +
                "\"confirmedBookings\":%d,\"cancelledBookings\":%d,\"confirmedPassengers\":%d," +
                "\"totalRevenue\":%.2f,\"totalRefunds\":%.2f,\"coachRevenue\":{",
                totalTrains, totalStations, totalStops, confirmedCount, cancelledCount, totalPax, totalRevenue, totalRefunds));
        int ci = 0;
        for (var e : coachRevenue.entrySet()) {
            if (ci++ > 0) json.append(",");
            json.append(String.format(Locale.US, "\"%s\":%.2f", escapeJson(e.getKey()), e.getValue()));
        }
        json.append("},\"trainTypes\":{");
        int ti = 0;
        for (var e : typeCounts.entrySet()) {
            if (ti++ > 0) json.append(",");
            json.append(String.format("\"%s\":%d", escapeJson(e.getKey()), e.getValue()));
        }
        json.append("}}");
        return json.toString();
    }

    private static void addTrainToDB(int trainNo, String trainName, String source, String destination,
                                     String depTime, String arrTime, String duration, int distanceKm,
                                     String trainType, String runningDays, int pantry,
                                     int s1, int s2, int s3, int sl,
                                     double f1, double f2, double f3, double fsl) throws SQLException {
        try (Connection conn = DriverManager.getConnection(DB_URL)) {
            conn.setAutoCommit(false);
            try {
                try (PreparedStatement ps = conn.prepareStatement(
                        "INSERT INTO trains (train_no, train_name, source, destination, departure_time, arrival_time, " +
                        "duration, distance_km, train_type, running_days, pantry, rating, " +
                        "seats_1ac, seats_2ac, seats_3ac, seats_sl, fare_1ac, fare_2ac, fare_3ac, fare_sl) " +
                        "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 4.5, ?, ?, ?, ?, ?, ?, ?, ?)")) {
                    ps.setInt(1, trainNo);
                    ps.setString(2, trainName);
                    ps.setString(3, source);
                    ps.setString(4, destination);
                    ps.setString(5, depTime);
                    ps.setString(6, arrTime);
                    ps.setString(7, duration);
                    ps.setInt(8, distanceKm);
                    ps.setString(9, trainType);
                    ps.setString(10, runningDays);
                    ps.setInt(11, pantry);
                    ps.setInt(12, s1);
                    ps.setInt(13, s2);
                    ps.setInt(14, s3);
                    ps.setInt(15, sl);
                    ps.setDouble(16, f1);
                    ps.setDouble(17, f2);
                    ps.setDouble(18, f3);
                    ps.setDouble(19, fsl);
                    ps.executeUpdate();
                }

                try (PreparedStatement rps = conn.prepareStatement(
                        "INSERT INTO train_routes (train_no, stop_seq, station_code, station_name, arrival_time, departure_time, halt_mins, distance_km, platform_no) " +
                        "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
                    rps.setInt(1, trainNo);
                    rps.setInt(2, 1);
                    rps.setString(3, source.substring(0, Math.min(3, source.length())).toUpperCase());
                    rps.setString(4, source);
                    rps.setString(5, "Origin");
                    rps.setString(6, depTime);
                    rps.setInt(7, 0);
                    rps.setInt(8, 0);
                    rps.setInt(9, 1);
                    rps.addBatch();

                    rps.setInt(1, trainNo);
                    rps.setInt(2, 2);
                    rps.setString(3, destination.substring(0, Math.min(3, destination.length())).toUpperCase());
                    rps.setString(4, destination);
                    rps.setString(5, arrTime);
                    rps.setString(6, "Terminates");
                    rps.setInt(7, 0);
                    rps.setInt(8, distanceKm);
                    rps.setInt(9, 1);
                    rps.addBatch();
                    rps.executeBatch();
                }

                conn.commit();
            } catch (SQLException e) {
                conn.rollback();
                throw e;
            }
        }
    }

    private static List<TrainReview> fetchReviews(int trainNo) {
        List<TrainReview> list = new ArrayList<>();
        String sql = trainNo > 0
                ? "SELECT * FROM train_reviews WHERE train_no = ? ORDER BY id DESC"
                : "SELECT * FROM train_reviews ORDER BY id DESC LIMIT 20";
        try (Connection conn = DriverManager.getConnection(DB_URL);
             PreparedStatement ps = conn.prepareStatement(sql)) {
            if (trainNo > 0) ps.setInt(1, trainNo);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    list.add(new TrainReview(
                        rs.getInt("id"), rs.getInt("train_no"),
                        rs.getString("reviewer_name"), rs.getInt("rating"),
                        rs.getString("comment"), rs.getString("created_at")
                    ));
                }
            }
        } catch (SQLException e) { e.printStackTrace(); }
        return list;
    }

    private static void addReviewToDB(int trainNo, String reviewer, int rating, String comment) throws SQLException {
        String date = LocalDateTime.now().format(DateTimeFormatter.ISO_LOCAL_DATE);
        try (Connection conn = DriverManager.getConnection(DB_URL)) {
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO train_reviews (train_no, reviewer_name, rating, comment, created_at) VALUES (?, ?, ?, ?, ?)")) {
                ps.setInt(1, trainNo);
                ps.setString(2, reviewer);
                ps.setInt(3, rating);
                ps.setString(4, comment);
                ps.setString(5, date);
                ps.executeUpdate();
            }
            try (PreparedStatement upd = conn.prepareStatement(
                    "UPDATE trains SET rating = ROUND((SELECT AVG(rating) FROM train_reviews WHERE train_no = ?), 1) WHERE train_no = ?")) {
                upd.setInt(1, trainNo);
                upd.setInt(2, trainNo);
                upd.executeUpdate();
            }
        }
    }

    private static void exportBookingsToCSV(String fileName) throws IOException {
        try (BufferedWriter writer = new BufferedWriter(new FileWriter(fileName))) {
            writer.write("PNR,TrainNo,Coach,JourneyDate,Quota,Meal,PassengerCount,PassengersAndSeats,TotalFare,Status\n");
            for (Ticket t : pnrCache.values()) {
                writer.write(String.format(Locale.US, "%s,%d,%s,%s,%s,%s,%d,\"%s\",%.2f,%s\n",
                        t.pnr, t.trainNo, t.coachType,
                        t.journeyDate == null ? "" : t.journeyDate,
                        t.quota == null ? "GENERAL" : t.quota,
                        t.mealPreference == null ? "None" : t.mealPreference,
                        t.passengerCount, t.passengerSummary, t.totalFare, t.status));
            }
        }
    }

    private static String getSeatColumnName(String coach) {
        return switch (coach) {
            case "1AC" -> "seats_1ac";
            case "2AC" -> "seats_2ac";
            case "3AC" -> "seats_3ac";
            default -> "seats_sl";
        };
    }

    private static String generateUniquePNR() {
        Random rnd = new Random();
        String pnr;
        do {
            StringBuilder sb = new StringBuilder("PNR");
            for (int i = 0; i < 7; i++) sb.append(rnd.nextInt(10));
            pnr = sb.toString();
        } while (!generatedPnrs.add(pnr));
        return pnr;
    }

    private static String trainToJson(Train t) {
        return String.format(Locale.US,
            "{\"trainNo\":%d,\"trainName\":\"%s\",\"source\":\"%s\",\"destination\":\"%s\"," +
            "\"time\":\"%s\",\"arrivalTime\":\"%s\",\"duration\":\"%s\",\"distanceKm\":%d," +
            "\"trainType\":\"%s\",\"runningDays\":\"%s\",\"pantry\":%d,\"rating\":%.1f," +
            "\"seats1AC\":%d,\"seats2AC\":%d,\"seats3AC\":%d,\"seatsSL\":%d," +
            "\"fare1AC\":%.2f,\"fare2AC\":%.2f,\"fare3AC\":%.2f,\"fareSL\":%.2f}",
            t.trainNo, escapeJson(t.trainName), escapeJson(t.source), escapeJson(t.destination),
            escapeJson(t.departureTime), escapeJson(t.arrivalTime), escapeJson(t.duration), t.distanceKm,
            escapeJson(t.trainType), escapeJson(t.runningDays), t.pantry, t.rating,
            t.seats1AC, t.seats2AC, t.seats3AC, t.seatsSL,
            t.fare1AC, t.fare2AC, t.fare3AC, t.fareSL
        );
    }

    private static String ticketToJson(Ticket t, boolean includePassengers) {
        StringBuilder sb = new StringBuilder();
        sb.append(String.format(Locale.US,
            "{\"success\":true,\"pnr\":\"%s\",\"trainNo\":%d,\"trainName\":\"%s\"," +
            "\"source\":\"%s\",\"destination\":\"%s\",\"departureTime\":\"%s\",\"arrivalTime\":\"%s\"," +
            "\"coach\":\"%s\",\"count\":%d,\"passengers\":\"%s\",\"fare\":%.2f,\"refund\":%.2f," +
            "\"status\":\"%s\",\"journeyDate\":\"%s\",\"quota\":\"%s\",\"meal\":\"%s\"," +
            "\"phone\":\"%s\",\"email\":\"%s\",\"bookedAt\":\"%s\"",
            escapeJson(t.pnr), t.trainNo, escapeJson(t.trainName == null ? "" : t.trainName),
            escapeJson(t.source == null ? "" : t.source), escapeJson(t.destination == null ? "" : t.destination),
            escapeJson(t.departureTime == null ? "" : t.departureTime), escapeJson(t.arrivalTime == null ? "" : t.arrivalTime),
            escapeJson(t.coachType), t.passengerCount, escapeJson(t.passengerSummary),
            t.totalFare, t.refundAmount, escapeJson(t.status),
            escapeJson(t.journeyDate == null ? "" : t.journeyDate),
            escapeJson(t.quota == null ? "GENERAL" : t.quota),
            escapeJson(t.mealPreference == null ? "None" : t.mealPreference),
            escapeJson(t.contactPhone == null ? "" : t.contactPhone),
            escapeJson(t.contactEmail == null ? "" : t.contactEmail),
            escapeJson(t.bookedAt == null ? "" : t.bookedAt)
        ));
        if (includePassengers && t.passengerDetails != null) {
            sb.append(",\"passengerDetails\":[");
            for (int i = 0; i < t.passengerDetails.size(); i++) {
                Passenger p = t.passengerDetails.get(i);
                if (i > 0) sb.append(",");
                sb.append(String.format(Locale.US,
                    "{\"name\":\"%s\",\"age\":%d,\"gender\":\"%s\",\"berth\":\"%s\",\"seat\":\"%s\",\"fare\":%.2f}",
                    escapeJson(p.name), p.age, escapeJson(p.gender),
                    escapeJson(p.berthPreference), escapeJson(p.assignedSeat), p.individualFare));
            }
            sb.append("]");
        }
        sb.append("}");
        return sb.toString();
    }

    private static String escapeJson(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n")
                .replace("\r", "\\r");
    }

    private static Map<String, String> parseQuery(String query) {
        Map<String, String> map = new HashMap<>();
        if (query == null || query.isEmpty()) return map;
        for (String param : query.split("&")) {
            String[] pair = param.split("=", 2);
            if (pair.length == 2) {
                map.put(URLDecoder.decode(pair[0], StandardCharsets.UTF_8),
                        URLDecoder.decode(pair[1], StandardCharsets.UTF_8));
            } else if (pair.length == 1 && !pair[0].isEmpty()) {
                map.put(URLDecoder.decode(pair[0], StandardCharsets.UTF_8), "");
            }
        }
        return map;
    }

    private static Map<String, String> parseFormBody(HttpExchange exchange) throws IOException {
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        return parseQuery(body);
    }

    private static void sendJson(HttpExchange exchange, int code, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=UTF-8");
        exchange.sendResponseHeaders(code, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) { os.write(bytes); }
    }
}
