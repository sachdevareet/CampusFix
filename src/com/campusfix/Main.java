package com.campusfix;

import com.campusfix.api.ApiServer;
import com.campusfix.config.DBConnection;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;

public class Main {
    public static void main(String[] args) {
        try (Connection conn = DBConnection.getConnection();
             Statement stmt = conn.createStatement()) {
            System.out.println("Connected to campusfix_db successfully!");
            ResultSet rs = stmt.executeQuery("SELECT complaint_id, title, status FROM complaints");
            int count = 0;
            while (rs.next()) {
                count++;
                System.out.println(rs.getInt("complaint_id") + " | " + rs.getString("title") + " | " + rs.getString("status"));
            }
            System.out.println("Total complaints: " + count);
        } catch (Exception e) {
            e.printStackTrace();
        }

        try {
            ApiServer.start(8080);
        } catch (Exception e) {
            e.printStackTrace();
        }
    }
}