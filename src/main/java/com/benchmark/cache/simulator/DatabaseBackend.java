package com.benchmark.cache.simulator;

import com.benchmark.cache.model.CacheEntry;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;

import java.sql.*;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Real database backend using PostgreSQL with HikariCP connection pool.
 * 
 * This replaces BackendSimulator with actual database operations to measure
 * real-world latency and compare against caching strategies.
 * 
 * The database schema stores cache entries with their serialized payload,
 * simulating a typical key-value storage pattern.
 */
public class DatabaseBackend implements AutoCloseable {
    
    private final HikariDataSource dataSource;
    private final AtomicLong totalRequests = new AtomicLong(0);
    private final AtomicLong totalLatencyNanos = new AtomicLong(0);
    private final int payloadSizeBytes;
    
    // SQL statements
    private static final String CREATE_TABLE = """
        CREATE TABLE IF NOT EXISTS cache_entries (
            id VARCHAR(255) PRIMARY KEY,
            name VARCHAR(255),
            description TEXT,
            created_at BIGINT,
            updated_at BIGINT,
            payload BYTEA,
            tags TEXT[],
            version INT
        )
        """;
    
    private static final String SELECT_BY_ID = 
        "SELECT id, name, description, created_at, updated_at, payload, tags, version FROM cache_entries WHERE id = ?";
    
    private static final String UPSERT = """
        INSERT INTO cache_entries (id, name, description, created_at, updated_at, payload, tags, version)
        VALUES (?, ?, ?, ?, ?, ?, ?, ?)
        ON CONFLICT (id) DO UPDATE SET
            name = EXCLUDED.name,
            description = EXCLUDED.description,
            updated_at = EXCLUDED.updated_at,
            payload = EXCLUDED.payload,
            tags = EXCLUDED.tags,
            version = EXCLUDED.version
        """;
    
    private static final String DELETE_BY_ID = "DELETE FROM cache_entries WHERE id = ?";
    
    private static final String COUNT = "SELECT COUNT(*) FROM cache_entries";
    
    private static final String TRUNCATE = "TRUNCATE TABLE cache_entries";
    
    /**
     * Creates a database backend with connection to PostgreSQL.
     * 
     * @param jdbcUrl JDBC URL (e.g., jdbc:postgresql://localhost:5432/benchmark)
     * @param username Database username
     * @param password Database password
     * @param payloadSizeBytes Default payload size for generated entries
     */
    public DatabaseBackend(String jdbcUrl, String username, String password, int payloadSizeBytes) {
        this.payloadSizeBytes = payloadSizeBytes;
        
        HikariConfig config = new HikariConfig();
        config.setJdbcUrl(jdbcUrl);
        config.setUsername(username);
        config.setPassword(password);
        
        // Connection pool settings
        config.setMaximumPoolSize(32);
        config.setMinimumIdle(8);
        config.setConnectionTimeout(5000);
        config.setIdleTimeout(300000);
        config.setMaxLifetime(600000);
        
        // Performance settings
        config.addDataSourceProperty("cachePrepStmts", "true");
        config.addDataSourceProperty("prepStmtCacheSize", "250");
        config.addDataSourceProperty("prepStmtCacheSqlLimit", "2048");
        config.addDataSourceProperty("useServerPrepStmts", "true");
        
        this.dataSource = new HikariDataSource(config);
        
        // Initialize schema
        initializeSchema();
    }
    
    /**
     * Constructor using environment variables.
     */
    public DatabaseBackend(int payloadSizeBytes) {
        this(
            System.getenv().getOrDefault("DB_URL", "jdbc:postgresql://localhost:5432/benchmark"),
            System.getenv().getOrDefault("DB_USER", "postgres"),
            System.getenv().getOrDefault("DB_PASSWORD", "postgres"),
            payloadSizeBytes
        );
    }
    
    /**
     * Constructor with default payload size.
     */
    public DatabaseBackend() {
        this(1024);
    }
    
    private void initializeSchema() {
        try (Connection conn = dataSource.getConnection();
             Statement stmt = conn.createStatement()) {
            stmt.execute(CREATE_TABLE);
            System.out.println("Database schema initialized");
        } catch (SQLException e) {
            System.err.println("Warning: Could not initialize schema: " + e.getMessage());
        }
    }
    
    /**
     * Fetches an entry from the database.
     * If not found, creates and stores a new entry.
     */
    public CacheEntry fetch(String key) {
        long startTime = System.nanoTime();
        
        try (Connection conn = dataSource.getConnection();
             PreparedStatement stmt = conn.prepareStatement(SELECT_BY_ID)) {
            
            stmt.setString(1, key);
            
            try (ResultSet rs = stmt.executeQuery()) {
                if (rs.next()) {
                    CacheEntry entry = mapResultSet(rs);
                    recordLatency(startTime);
                    return entry;
                }
            }
            
            // Not found - create and store
            CacheEntry entry = CacheEntry.createSample(key, payloadSizeBytes);
            store(key, entry);
            recordLatency(startTime);
            return entry;
            
        } catch (SQLException e) {
            recordLatency(startTime);
            // Return a generated entry on error
            return CacheEntry.createSample(key, payloadSizeBytes);
        }
    }
    
    /**
     * Stores an entry in the database.
     */
    public void store(String key, CacheEntry entry) {
        long startTime = System.nanoTime();
        
        try (Connection conn = dataSource.getConnection();
             PreparedStatement stmt = conn.prepareStatement(UPSERT)) {
            
            stmt.setString(1, key);
            stmt.setString(2, entry.getName());
            stmt.setString(3, entry.getDescription());
            stmt.setLong(4, entry.getCreatedAt());
            stmt.setLong(5, entry.getUpdatedAt());
            stmt.setBytes(6, entry.getPayload());
            stmt.setArray(7, conn.createArrayOf("text", entry.getTags()));
            stmt.setInt(8, entry.getVersion());
            
            stmt.executeUpdate();
            
        } catch (SQLException e) {
            System.err.println("Error storing entry: " + e.getMessage());
        } finally {
            recordLatency(startTime);
        }
    }
    
    /**
     * Deletes an entry from the database.
     */
    public void delete(String key) {
        long startTime = System.nanoTime();
        
        try (Connection conn = dataSource.getConnection();
             PreparedStatement stmt = conn.prepareStatement(DELETE_BY_ID)) {
            
            stmt.setString(1, key);
            stmt.executeUpdate();
            
        } catch (SQLException e) {
            System.err.println("Error deleting entry: " + e.getMessage());
        } finally {
            recordLatency(startTime);
        }
    }
    
    /**
     * Pre-populates the database with test data.
     */
    public void populate(int numEntries) {
        System.out.println("Populating database with " + numEntries + " entries...");
        
        try (Connection conn = dataSource.getConnection()) {
            conn.setAutoCommit(false);
            
            try (PreparedStatement stmt = conn.prepareStatement(UPSERT)) {
                for (int i = 0; i < numEntries; i++) {
                    String key = "key-" + i;
                    CacheEntry entry = CacheEntry.createSample(key, payloadSizeBytes);
                    
                    stmt.setString(1, key);
                    stmt.setString(2, entry.getName());
                    stmt.setString(3, entry.getDescription());
                    stmt.setLong(4, entry.getCreatedAt());
                    stmt.setLong(5, entry.getUpdatedAt());
                    stmt.setBytes(6, entry.getPayload());
                    stmt.setArray(7, conn.createArrayOf("text", entry.getTags()));
                    stmt.setInt(8, entry.getVersion());
                    
                    stmt.addBatch();
                    
                    if (i % 1000 == 0) {
                        stmt.executeBatch();
                        conn.commit();
                        System.out.printf("  Inserted %d/%d entries%n", i, numEntries);
                    }
                }
                
                stmt.executeBatch();
                conn.commit();
            }
            
            conn.setAutoCommit(true);
            System.out.println("Database population complete");
            
        } catch (SQLException e) {
            System.err.println("Error populating database: " + e.getMessage());
        }
    }
    
    /**
     * Returns the number of entries in the database.
     */
    public int size() {
        try (Connection conn = dataSource.getConnection();
             Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(COUNT)) {
            
            if (rs.next()) {
                return rs.getInt(1);
            }
            
        } catch (SQLException e) {
            // Ignore
        }
        return 0;
    }
    
    /**
     * Clears all entries from the database.
     */
    public void clear() {
        try (Connection conn = dataSource.getConnection();
             Statement stmt = conn.createStatement()) {
            stmt.execute(TRUNCATE);
        } catch (SQLException e) {
            System.err.println("Error clearing database: " + e.getMessage());
        }
        resetStats();
    }
    
    private CacheEntry mapResultSet(ResultSet rs) throws SQLException {
        String[] tags = null;
        Array tagsArray = rs.getArray("tags");
        if (tagsArray != null) {
            tags = (String[]) tagsArray.getArray();
        }
        
        return new CacheEntry(
            rs.getString("id"),
            rs.getString("name"),
            rs.getString("description"),
            rs.getLong("created_at"),
            rs.getLong("updated_at"),
            rs.getBytes("payload"),
            tags,
            rs.getInt("version")
        );
    }
    
    private void recordLatency(long startTime) {
        long elapsed = System.nanoTime() - startTime;
        totalRequests.incrementAndGet();
        totalLatencyNanos.addAndGet(elapsed);
    }
    
    public long getTotalRequests() {
        return totalRequests.get();
    }
    
    public double getAverageLatencyMicros() {
        long requests = totalRequests.get();
        return requests > 0 ? (totalLatencyNanos.get() / requests) / 1000.0 : 0;
    }
    
    public int getPayloadSizeBytes() {
        return payloadSizeBytes;
    }
    
    public void resetStats() {
        totalRequests.set(0);
        totalLatencyNanos.set(0);
    }
    
    /**
     * Tests database connectivity.
     */
    public boolean testConnection() {
        try (Connection conn = dataSource.getConnection()) {
            return conn.isValid(5);
        } catch (SQLException e) {
            return false;
        }
    }
    
    /**
     * Returns connection pool statistics.
     */
    public String getPoolStats() {
        return String.format(
            "HikariCP - Active: %d, Idle: %d, Waiting: %d, Total: %d",
            dataSource.getHikariPoolMXBean().getActiveConnections(),
            dataSource.getHikariPoolMXBean().getIdleConnections(),
            dataSource.getHikariPoolMXBean().getThreadsAwaitingConnection(),
            dataSource.getHikariPoolMXBean().getTotalConnections()
        );
    }
    
    @Override
    public void close() {
        if (dataSource != null && !dataSource.isClosed()) {
            dataSource.close();
        }
    }
}
