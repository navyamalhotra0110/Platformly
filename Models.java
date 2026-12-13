import java.util.List;

/**
 * Coach classes supported by PLATFORMLY with their prefix codes and capacity per coach.
 */
enum CoachType {
    FIRST_AC("1AC", "H1", 24),
    SECOND_AC("2AC", "A1", 48),
    THIRD_AC("3AC", "B1", 64),
    SLEEPER("SL", "S4", 72);

    final String code;
    final String coachPrefix;
    final int capacity;

    CoachType(String code, String coachPrefix, int capacity) {
        this.code = code;
        this.coachPrefix = coachPrefix;
        this.capacity = capacity;
    }

    public static CoachType fromCode(String code) {
        if (code == null) return SLEEPER;
        for (CoachType c : values()) {
            if (c.code.equalsIgnoreCase(code.trim())) return c;
        }
        return SLEEPER;
    }
}

/**
 * Reservation quotas affecting pricing and eligibility rules.
 */
enum QuotaType {
    GENERAL("GENERAL", 1.0),
    TATKAL("TATKAL", 1.15),
    LADIES("LADIES", 1.0),
    SENIOR("SENIOR", 1.0);

    final String code;
    final double multiplier;

    QuotaType(String code, double multiplier) {
        this.code = code;
        this.multiplier = multiplier;
    }

    public static QuotaType fromCode(String code) {
        if (code == null) return GENERAL;
        for (QuotaType q : values()) {
            if (q.code.equalsIgnoreCase(code.trim())) return q;
        }
        return GENERAL;
    }
}

interface Bookable {
    double calculatePassengerFare(double baseFare, int age, QuotaType quota);
}

abstract class Person {
    protected String name;
    protected int age;
    protected String gender;

    public Person(String name, int age, String gender) {
        this.name = name;
        this.age = age;
        this.gender = gender;
    }
}

class Passenger extends Person {
    String berthPreference;
    String assignedSeat;
    double individualFare;

    public Passenger(String name, int age, String gender, String berthPreference) {
        super(name, age, gender);
        this.berthPreference = (berthPreference == null || berthPreference.isBlank()) ? "No Preference" : berthPreference;
    }
}

class Station {
    String code, name, state, zone, category;
    int platforms;

    public Station(String code, String name, String state, String zone, int platforms, String category) {
        this.code = code;
        this.name = name;
        this.state = state;
        this.zone = zone;
        this.platforms = platforms;
        this.category = category;
    }
}

class RouteStop {
    int trainNo, stopSeq, haltMins, distanceKm, platformNo;
    String stationCode, stationName, arrivalTime, departureTime;

    public RouteStop(int trainNo, int stopSeq, String stationCode, String stationName,
                     String arrivalTime, String departureTime, int haltMins, int distanceKm, int platformNo) {
        this.trainNo = trainNo;
        this.stopSeq = stopSeq;
        this.stationCode = stationCode;
        this.stationName = stationName;
        this.arrivalTime = arrivalTime;
        this.departureTime = departureTime;
        this.haltMins = haltMins;
        this.distanceKm = distanceKm;
        this.platformNo = platformNo;
    }
}

class Train implements Bookable, Comparable<Train> {
    int trainNo;
    String trainName, source, destination, departureTime;
    String arrivalTime, duration, trainType, runningDays;
    int distanceKm, pantry;
    double rating;
    int seats1AC, seats2AC, seats3AC, seatsSL;
    double fare1AC, fare2AC, fare3AC, fareSL;

    public Train(int trainNo, String trainName, String source, String destination, String departureTime,
                 String arrivalTime, String duration, int distanceKm, String trainType, String runningDays,
                 int pantry, double rating,
                 int seats1AC, int seats2AC, int seats3AC, int seatsSL,
                 double fare1AC, double fare2AC, double fare3AC, double fareSL) {
        this.trainNo = trainNo;
        this.trainName = trainName;
        this.source = source;
        this.destination = destination;
        this.departureTime = departureTime;
        this.arrivalTime = arrivalTime;
        this.duration = duration;
        this.distanceKm = distanceKm;
        this.trainType = trainType;
        this.runningDays = runningDays;
        this.pantry = pantry;
        this.rating = rating;
        this.seats1AC = seats1AC;
        this.seats2AC = seats2AC;
        this.seats3AC = seats3AC;
        this.seatsSL = seatsSL;
        this.fare1AC = fare1AC;
        this.fare2AC = fare2AC;
        this.fare3AC = fare3AC;
        this.fareSL = fareSL;
    }

    public int getSeatsForCoach(String coach) {
        switch (coach) {
            case "1AC": return seats1AC;
            case "2AC": return seats2AC;
            case "3AC": return seats3AC;
            default: return seatsSL;
        }
    }

    public double getFareForCoach(String coach) {
        switch (coach) {
            case "1AC": return fare1AC;
            case "2AC": return fare2AC;
            case "3AC": return fare3AC;
            default: return fareSL;
        }
    }

    @Override
    public double calculatePassengerFare(double baseFare, int age, QuotaType quota) {
        double fareAfterQuota = baseFare * quota.multiplier;
        if (age < 12) {
            fareAfterQuota *= 0.50; // 50% Child concession
        } else if (age >= 60) {
            fareAfterQuota *= 0.80; // 20% Senior Citizen concession
        }
        return Math.round((fareAfterQuota * 1.05) * 100.0) / 100.0; // 5% GST
    }

    @Override
    public int compareTo(Train other) {
        return Integer.compare(this.trainNo, other.trainNo);
    }
}

class Ticket {
    String pnr, coachType, status, journeyDate, quota, mealPreference, contactPhone, contactEmail, bookedAt;
    String trainName, source, destination, departureTime, arrivalTime;
    int trainNo, passengerCount;
    String passengerSummary;
    double totalFare, refundAmount;
    List<Passenger> passengerDetails;

    public Ticket(String pnr, int trainNo, String coachType, int passengerCount,
                  String passengerSummary, double totalFare, String status,
                  String journeyDate, String quota, String mealPreference,
                  String contactPhone, String contactEmail, String bookedAt, double refundAmount) {
        this.pnr = pnr;
        this.trainNo = trainNo;
        this.coachType = coachType;
        this.passengerCount = passengerCount;
        this.passengerSummary = passengerSummary;
        this.totalFare = totalFare;
        this.status = status;
        this.journeyDate = journeyDate;
        this.quota = quota;
        this.mealPreference = mealPreference;
        this.contactPhone = contactPhone;
        this.contactEmail = contactEmail;
        this.bookedAt = bookedAt;
        this.refundAmount = refundAmount;
    }
}

class TrainReview {
    int id, trainNo, rating;
    String reviewerName, comment, createdAt;

    public TrainReview(int id, int trainNo, String reviewerName, int rating, String comment, String createdAt) {
        this.id = id;
        this.trainNo = trainNo;
        this.reviewerName = reviewerName;
        this.rating = rating;
        this.comment = comment;
        this.createdAt = createdAt;
    }
}

class SeatNotAvailableException extends Exception {
    public SeatNotAvailableException(String msg) { super(msg); }
}

class InvalidPNRException extends Exception {
    public InvalidPNRException(String msg) { super(msg); }
}

class ApiResponse<T> {
    boolean success;
    String message;
    T data;

    public ApiResponse(boolean success, String message, T data) {
        this.success = success;
        this.message = message;
        this.data = data;
    }
}
