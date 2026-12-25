package com.campusfix.dao;

import com.campusfix.config.DBConnection;
import com.campusfix.model.Complaint;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

public class ComplaintDAO {
    public boolean createComplaint(int userId, int deptId, String title, String description) {
        return createComplaint(userId, title, description, "MEDIUM");
    }

    public boolean createComplaint(int userId, String title, String description, String priority) {
        String sql = "INSERT INTO complaints (user_id, title, description, priority, status) VALUES (?, ?, ?, ?, 'PENDING')";
        try (Connection conn = DBConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, userId);
            ps.setString(2, title);
            ps.setString(3, description);
            ps.setString(4, priority);
            return ps.executeUpdate() > 0;
        } catch (SQLException e) {
            System.out.println("Create complaint error: " + e.getMessage());
            return false;
        }
    }

    public List<Complaint> getAllComplaints() {
        List<Complaint> list = new ArrayList<>();
        String sql = "SELECT complaint_id, user_id, title, description, priority, status, created_at FROM complaints ORDER BY created_at DESC";
        try (Connection conn = DBConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                Complaint c = new Complaint();
                c.setComplaintId(rs.getInt("complaint_id"));
                c.setUserId(rs.getInt("user_id"));
                c.setTitle(rs.getString("title"));
                c.setDescription(rs.getString("description"));
                c.setStatus(rs.getString("status"));
                c.setCreatedAt(rs.getTimestamp("created_at"));
                list.add(c);
            }
        } catch (SQLException e) {
            System.out.println("Fetch complaints error: " + e.getMessage());
        }
        return list;
    }
}