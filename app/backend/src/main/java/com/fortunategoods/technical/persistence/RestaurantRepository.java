package com.fortunategoods.technical.persistence;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import com.fortunategoods.domain.restaurant.menu.MenuItem;
import com.fortunategoods.domain.restaurant.Restaurant;
import com.fortunategoods.domain.restaurant.RestaurantStatus;

// Adds and finds restaurants and changes their status in the database (#24, #149).
//
// How every method works:
//   1. write the SQL, with a ? for each value
//   2. jdbc runs it and puts the values in place of the ? (in order)
//
// This only saves the status. The rules for open / paused / closed are in the Domain (R-ORD-02).
@Repository
public class RestaurantRepository {

    private final JdbcTemplate jdbc;
    private final MenuItemRepository menuItemRepository;

    // Spring gives us both of these. We use menuItemRepository to get each restaurant's menu.
    public RestaurantRepository(JdbcTemplate jdbc, MenuItemRepository menuItemRepository) {
        this.jdbc = jdbc;
        this.menuItemRepository = menuItemRepository;
    }

    // Returns every restaurant, each with its menu.
    // readOnly transaction: toRestaurant loads each menu while this query is still open, and inside a transaction
    // that menu query reuses this connection. Without it, each request needs 2 pool connections at once, and 10
    // requests at the same time take all 10 and wait for each other until they time out (load test, 50 students).
    @Transactional(readOnly = true)
    public List<Restaurant> findAll() {
        String sql = "SELECT * FROM restaurants ORDER BY id";
        return jdbc.query(sql, (row, rowNumber) -> toRestaurant(row));
    }

    // Returns the restaurant with this id, or null if there is none. readOnly transaction: same reason as findAll.
    @Transactional(readOnly = true)
    public Restaurant findById(String id) {
        String sql = "SELECT * FROM restaurants WHERE id = ?";
        List<Restaurant> found = jdbc.query(sql, (row, rowNumber) -> toRestaurant(row), Integer.parseInt(id));
        if (found.isEmpty()) {
            return null;
        }
        return found.get(0);
    }

    // Saves a new restaurant with an empty menu, and returns its new id. Used by seeding (#26) and restaurant sign-up (#143).
    // cuisine and address are passed separately because the Restaurant class does not have them yet.
    // address is required, cuisine can be null.
    // @Transactional means: if one of the two inserts fails, neither is saved.
    @Transactional
    public String add(Restaurant restaurant, String cuisine, String address) {
        // RETURNING id gives us back the id the database just made for this restaurant.
        String sql = "INSERT INTO restaurants (name, status, latitude, longitude, cuisine, address) VALUES (?, ?, ?, ?, ?, ?) RETURNING id";
        Integer id = jdbc.queryForObject(sql, Integer.class, restaurant.getName(), restaurant.getStatus().name(),
                restaurant.getLatitude(), restaurant.getLongitude(), cuisine, address);

        jdbc.update("INSERT INTO menus (restaurant_id) VALUES (?)", id);
        return String.valueOf(id);
    }

    // Changes the restaurant's status to OPEN, PAUSED or CLOSED.
    // The names of each restaurant's sold-out items, by restaurant id. A restaurant with none is left out.
    public Map<String, List<String>> findSoldOutItemNames() {
        String sql = """
            SELECT menus.restaurant_id, menu_items.name
            FROM menu_items
            JOIN menus ON menus.id = menu_items.menu_id
            WHERE menu_items.status = 'SOLD_OUT' AND menu_items.removed = FALSE
            ORDER BY menu_items.id
            """;
        Map<String, List<String>> names = new HashMap<>();
        jdbc.query(sql, row -> {
            names.computeIfAbsent(row.getString("restaurant_id"), id -> new ArrayList<>()).add(row.getString("name"));
        });
        return names;
    }

    public void updateStatus(String id, RestaurantStatus status) {
        String sql = "UPDATE restaurants SET status = ? WHERE id = ?";
        jdbc.update(sql, status.name(), Integer.parseInt(id));
    }

    // Turns one row of the restaurants table into a Restaurant, with its menu.
    private Restaurant toRestaurant(ResultSet row) throws SQLException {
        String id = row.getString("id");
        List<MenuItem> menu = menuItemRepository.findByRestaurantId(id);
        return new Restaurant(
                id,
                row.getString("name"),
                RestaurantStatus.valueOf(row.getString("status")),
                row.getDouble("latitude"),
                row.getDouble("longitude"),
                menu);
    }
}
