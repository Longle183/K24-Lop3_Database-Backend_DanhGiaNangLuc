package vn.rikkei.cinemabox.booking;

import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.startsWith;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;
import vn.rikkei.cinemabox.showtime.ShowtimeRepository;

@SpringBootTest
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class BookingControllerTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ShowtimeRepository showtimeRepository;

    @Autowired
    private BookingRepository bookingRepository;

    @Test
    void xemChiTietVeCancelledTraVe200() throws Exception {
        mvc.perform(get("/api/bookings/3"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(3))
                .andExpect(jsonPath("$.customerName").value("Nguyễn Văn An"))
                .andExpect(jsonPath("$.movieTitle").value("Hành Tinh Cát Đỏ"))
                .andExpect(jsonPath("$.startTime").value("2026-12-04T20:30:00"))
                .andExpect(jsonPath("$.quantity").value(2))
                .andExpect(jsonPath("$.totalAmount").value(180000))
                .andExpect(jsonPath("$.status").value("CANCELLED"));
    }

    @Test
    void xemChiTietVeConfirmedTraVe200() throws Exception {
        mvc.perform(get("/api/bookings/1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(1))
                .andExpect(jsonPath("$.status").value("CONFIRMED"));
    }

    @Test
    void xemChiTietVeKhongTonTaiTraVe404() throws Exception {
        mvc.perform(get("/api/bookings/9999"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.error").value("NOT_FOUND"))
                .andExpect(jsonPath("$.path").value("/api/bookings/9999"));
    }

    @Test
    void datVeThanhCongKhachStandard() throws Exception {
        String body = """
                { "customerId": 2, "showtimeId": 9, "quantity": 2 }
                """;

        mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNumber())
                .andExpect(jsonPath("$.customerId").value(2))
                .andExpect(jsonPath("$.showtimeId").value(9))
                .andExpect(jsonPath("$.quantity").value(2))
                .andExpect(jsonPath("$.totalAmount").value(160000))
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.paymentRef").value(startsWith("PAY-")))
                .andExpect(jsonPath("$.createdAt").exists());

        assertEquals(98, showtimeRepository.findById(9L).orElseThrow().getAvailableSeats());
    }

    @Test
    void datVeThanhCongKhachGoldDuocGiam15PhanTram() throws Exception {
        // customer 1 (GOLD), showtime 9 (price 80000), qty 2 -> 160000 * 85 / 100 = 136000
        String body = """
                { "customerId": 1, "showtimeId": 9, "quantity": 2 }
                """;

        mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.totalAmount").value(136000))
                .andExpect(jsonPath("$.status").value("CONFIRMED"));
    }

    @Test
    void datVeDuLieuSaiTraVe400ValidationFailed() throws Exception {
        String body = """
                { "customerId": null, "quantity": 9 }
                """;

        mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details[*].field", hasItem("customerId")))
                .andExpect(jsonPath("$.details[*].field", hasItem("showtimeId")))
                .andExpect(jsonPath("$.details[*].field", hasItem("quantity")));
    }

    @Test
    void datVeKhongTonTaiKhachHoacSuatTraVe404() throws Exception {
        mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "customerId": 9999, "showtimeId": 9, "quantity": 1 }
                                """))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("NOT_FOUND"));

        mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "customerId": 2, "showtimeId": 9999, "quantity": 1 }
                                """))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("NOT_FOUND"));
    }

    @Test
    void datVeHetGheTraVe409NotEnoughSeats() throws Exception {
        // showtime 10 has 0 available_seats
        mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "customerId": 2, "showtimeId": 10, "quantity": 1 }
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.error").value("NOT_ENOUGH_SEATS"));

        assertEquals(0, showtimeRepository.findById(10L).orElseThrow().getAvailableSeats());
    }

    @Test
    void datVeVuotHanMucThanhToanTraVe402PaymentFailed() throws Exception {
        // showtime 14: price 250000, available_seats 40; qty 5 -> 1_250_000 > 1_000_000
        long countBefore = bookingRepository.count();

        mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "customerId": 2, "showtimeId": 14, "quantity": 5 }
                                """))
                .andExpect(status().isPaymentRequired())
                .andExpect(jsonPath("$.status").value(402))
                .andExpect(jsonPath("$.error").value("PAYMENT_FAILED"));

        assertEquals(40, showtimeRepository.findById(14L).orElseThrow().getAvailableSeats());
        assertEquals(countBefore, bookingRepository.count());
    }

    @Test
    void datVeDongThoiKhongBiAmGhe() throws Exception {
        // showtime 7 has 8 available_seats; 2 concurrent requests of 5 seats each
        ExecutorService pool = Executors.newFixedThreadPool(2);
        Callable<Integer> task = () -> mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "customerId": 2, "showtimeId": 7, "quantity": 5 }
                                """))
                .andReturn().getResponse().getStatus();

        List<Future<Integer>> results = pool.invokeAll(List.of(task, task));
        pool.shutdown();

        List<Integer> statuses = results.stream().map(f -> {
            try {
                return f.get();
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        }).sorted().toList();

        assertEquals(List.of(201, 409), statuses);
        assertEquals(3, showtimeRepository.findById(7L).orElseThrow().getAvailableSeats());
    }

    @Test
    void datVeDongThoiNhieuLuongLanThanhToanThatBaiGiuDungSoGhe() throws Exception {
        // showtime 14: price 250000, available_seats 40
        // 8 requests of qty=4 (total 1_000_000 -> 201, total 32 seats)
        // + 4 requests of qty=5 (total 1_250_000 -> 402 PAYMENT_FAILED)
        // + 3 requests of qty=4 (some succeed up to 40 seats, remaining get 409)
        int initialSeats = showtimeRepository.findById(14L).orElseThrow().getAvailableSeats();
        long initialConfirmedCount = bookingRepository.findAll().stream()
                .filter(b -> b.getShowtime().getId().equals(14L) && "CONFIRMED".equals(b.getStatus()))
                .count();

        ExecutorService pool = Executors.newFixedThreadPool(15);
        List<Callable<Integer>> tasks = new java.util.ArrayList<>();
        for (int i = 0; i < 11; i++) {
            tasks.add(() -> mvc.perform(post("/api/bookings")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    { "customerId": 2, "showtimeId": 14, "quantity": 4 }
                                    """))
                    .andReturn().getResponse().getStatus());
        }
        for (int i = 0; i < 4; i++) {
            tasks.add(() -> mvc.perform(post("/api/bookings")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    { "customerId": 2, "showtimeId": 14, "quantity": 5 }
                                    """))
                    .andReturn().getResponse().getStatus());
        }

        List<Future<Integer>> futures = pool.invokeAll(tasks);
        pool.shutdown();

        int createdCount = 0;
        int failedPaymentCount = 0;
        int notEnoughSeatsCount = 0;
        for (Future<Integer> f : futures) {
            int s = f.get();
            if (s == 201) createdCount++;
            else if (s == 402) failedPaymentCount++;
            else if (s == 409) notEnoughSeatsCount++;
        }

        assertEquals(10, createdCount);
        assertEquals(4, failedPaymentCount);
        assertEquals(1, notEnoughSeatsCount);

        int remainingSeats = showtimeRepository.findById(14L).orElseThrow().getAvailableSeats();
        assertEquals(0, remainingSeats);

        List<Booking> confirmedForShowtime = bookingRepository.findAll().stream()
                .filter(b -> b.getShowtime().getId().equals(14L) && "CONFIRMED".equals(b.getStatus()))
                .toList();
        assertEquals(initialConfirmedCount + createdCount, confirmedForShowtime.size());
        int totalBookedSeats = confirmedForShowtime.stream().mapToInt(Booking::getQuantity).sum();
        assertEquals(initialSeats, remainingSeats + totalBookedSeats);
        confirmedForShowtime.forEach(b -> org.junit.jupiter.api.Assertions.assertNotNull(b.getPaymentRef()));
    }
}
