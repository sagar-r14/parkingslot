import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.List;
import javax.imageio.ImageIO;
import javax.swing.*;
import javax.swing.border.CompoundBorder;
import javax.swing.border.EmptyBorder;
import javax.swing.border.LineBorder;

public class ParkingWebServer extends JFrame {

    static class ParkingFullException extends Exception {
        public ParkingFullException(String msg) { super(msg); }
    }

    static class VehicleNotFoundException extends Exception {
        public VehicleNotFoundException(String msg) { super(msg); }
    }

    enum SlotStatus { AVAILABLE, OCCUPIED }

    enum VehicleType {
        TWO_WHEELER(20.0, "Bike"),
        FOUR_WHEELER(50.0, "Car");

        final double hourlyRate;
        final String label;
        VehicleType(double rate, String label) { this.hourlyRate = rate; this.label = label; }
    }

    static class Vehicle {
        final String plate;
        final VehicleType type;
        final LocalDateTime entry;
        Vehicle(String plate, VehicleType type, LocalDateTime entry) {
            this.plate = plate.toUpperCase();
            this.type = type;
            this.entry = entry;
        }
    }

    static class ParkingSlot {
        final int floor;
        final int slotNum;
        final String id;
        final VehicleType supported;
        SlotStatus status = SlotStatus.AVAILABLE;
        Vehicle vehicle;
        ParkingSlot(int floor, int slotNum, VehicleType supported) {
            this.floor = floor;
            this.slotNum = slotNum;
            this.id = "F" + floor + "-S" + slotNum;
            this.supported = supported;
        }
    }

    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("HH:mm:ss");

    // White + Purple palette
    private static final Color BG_TOP = Color.WHITE;
    private static final Color BG_BOTTOM = new Color(243, 232, 255);
    private static final Color PANEL_WHITE = Color.WHITE;
    private static final Color BORDER_PURPLE = new Color(196, 181, 253);
    private static final Color TEXT_DARK = new Color(46, 16, 101);
    private static final Color TEXT_MUTED = new Color(107, 33, 168);
    private static final Color PURPLE_PRIMARY = new Color(126, 34, 206);
    private static final Color PURPLE_DEEP = new Color(88, 28, 135);
    private static final Color FREE_BG = new Color(250, 245, 255);
    private static final Color FREE_BORDER = new Color(16, 185, 129);
    private static final Color OCC_BG = new Color(243, 232, 255);
    private static final Color OCC_BORDER = new Color(147, 51, 234);

    private final List<ParkingSlot> slots = new ArrayList<>();
    private final Map<String, ParkingSlot> active = new HashMap<>();
    private final Map<Integer, Integer> floorSlotCounters = new HashMap<>();
    private int defaultBikeSlots = 2;
    private int defaultCarSlots = 2;
    private int floorCount = 0;
    private double revenue = 0.0;

    private final JPanel gridPanel = new JPanel(new GridLayout(0, 4, 12, 12));
    private final JComboBox<String> floorFilterBox = new JComboBox<>();
    private final JLabel clockLabel = new JLabel("Time: --:--:--");
    private final JLabel floorSummaryLabel = new JLabel("Floors: 0");
    private final JLabel revenueLabel = new JLabel("Revenue: Rs. 0.00");
    private final JLabel statusLabel = new JLabel("Ready");
    private final JTextField plateField = new JTextField(12);
    private final JComboBox<VehicleType> typeBox = new JComboBox<>(VehicleType.values());

    public ParkingGUI() {
        setTitle("Smart City Multi-Level Parking Allocator");
        setSize(980, 640);
        setDefaultCloseOperation(EXIT_ON_CLOSE);
        setLocationRelativeTo(null);

        GradientPanel root = new GradientPanel();
        root.setLayout(new BorderLayout(14, 14));
        root.setBorder(new EmptyBorder(18, 18, 18, 18));
        setContentPane(root);

        // Header
        JPanel header = new JPanel(new BorderLayout(10, 0));
        header.setBackground(PANEL_WHITE);
        header.setBorder(new CompoundBorder(new LineBorder(BORDER_PURPLE, 1, true), new EmptyBorder(12, 16, 12, 16)));

        JLabel title = new JLabel("Smart City Parking Allocator");
        title.setFont(new Font("SansSerif", Font.BOLD, 22));
        title.setForeground(TEXT_DARK);

        JPanel stats = new JPanel(new FlowLayout(FlowLayout.RIGHT, 12, 0));
        stats.setOpaque(false);
        clockLabel.setFont(new Font("Monospaced", Font.BOLD, 13));
        clockLabel.setForeground(PURPLE_PRIMARY);
        floorSummaryLabel.setFont(new Font("SansSerif", Font.BOLD, 13));
        floorSummaryLabel.setForeground(PURPLE_DEEP);
        revenueLabel.setFont(new Font("SansSerif", Font.BOLD, 14));
        revenueLabel.setForeground(TEXT_DARK);

        JButton settingsBtn = styledButton("Settings", PURPLE_DEEP);
        settingsBtn.addActionListener(e -> openSettingsDialog());

        stats.add(clockLabel);
        stats.add(floorSummaryLabel);
        stats.add(revenueLabel);
        stats.add(settingsBtn);

        header.add(title, BorderLayout.WEST);
        header.add(stats, BorderLayout.EAST);
        root.add(header, BorderLayout.NORTH);

        // Floor View bar (only Floor View) + Slot grid
        JPanel centerWrap = new JPanel(new BorderLayout(0, 10));
        centerWrap.setOpaque(false);

        JPanel floorBar = new JPanel(new FlowLayout(FlowLayout.LEFT, 10, 4));
        floorBar.setBackground(PANEL_WHITE);
        floorBar.setBorder(new CompoundBorder(new LineBorder(BORDER_PURPLE, 1, true), new EmptyBorder(6, 12, 6, 12)));

        JLabel viewLbl = new JLabel("Floor View:");
        viewLbl.setForeground(TEXT_DARK);
        viewLbl.setFont(new Font("SansSerif", Font.BOLD, 13));
        floorFilterBox.setBackground(Color.WHITE);
        floorFilterBox.addActionListener(e -> refreshGrid());

        floorBar.add(viewLbl);
        floorBar.add(floorFilterBox);

        gridPanel.setOpaque(false);
        JScrollPane scroll = new JScrollPane(gridPanel);
        scroll.setOpaque(false);
        scroll.getViewport().setOpaque(false);
        scroll.setBorder(null);

        centerWrap.add(floorBar, BorderLayout.NORTH);
        centerWrap.add(scroll, BorderLayout.CENTER);
        root.add(centerWrap, BorderLayout.CENTER);

        // Controls
        JPanel controls = new JPanel(new FlowLayout(FlowLayout.LEFT, 10, 8));
        controls.setBackground(PANEL_WHITE);
        controls.setBorder(new CompoundBorder(new LineBorder(BORDER_PURPLE, 1, true), new EmptyBorder(8, 12, 8, 12)));

        JLabel plateLbl = new JLabel("Plate:");
        plateLbl.setForeground(TEXT_DARK);
        plateLbl.setFont(new Font("SansSerif", Font.BOLD, 13));
        plateField.setFont(new Font("SansSerif", Font.PLAIN, 14));
        plateField.setBackground(Color.WHITE);
        plateField.setForeground(TEXT_DARK);

        typeBox.setBackground(Color.WHITE);
        typeBox.setRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> list, Object value, int index,
                                                          boolean isSelected, boolean cellHasFocus) {
                super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
                if (value instanceof VehicleType) {
                    VehicleType vt = (VehicleType) value;
                    setText(vt.label + " (Rs." + (int) vt.hourlyRate + "/hr)");
                }
                return this;
            }
        });

        JButton parkBtn = styledButton("Park Vehicle", new Color(124, 58, 237));
        JButton exitBtn = styledButton("Exit & Bill", new Color(162, 28, 175));

        parkBtn.addActionListener(e -> handlePark());
        exitBtn.addActionListener(e -> handleExit());

        controls.add(plateLbl);
        controls.add(plateField);
        controls.add(typeBox);
        controls.add(parkBtn);
        controls.add(exitBtn);

        statusLabel.setForeground(PURPLE_DEEP);
        statusLabel.setFont(new Font("SansSerif", Font.BOLD, 13));
        statusLabel.setBorder(new EmptyBorder(6, 4, 0, 4));

        JPanel bottom = new JPanel(new BorderLayout());
        bottom.setOpaque(false);
        bottom.add(controls, BorderLayout.CENTER);
        bottom.add(statusLabel, BorderLayout.SOUTH);
        root.add(bottom, BorderLayout.SOUTH);

        runStartupSetupDialog();

        javax.swing.Timer ticker = new javax.swing.Timer(1000, e -> {
            clockLabel.setText("Time: " + LocalDateTime.now().format(TIME_FMT));
            refreshGrid();
        });
        ticker.start();
    }

    private void openSettingsDialog() {
        JDialog dialog = new JDialog(this, "Settings — Floors & Parking Slots", true);
        dialog.setSize(460, 285);
        dialog.setLocationRelativeTo(this);
        dialog.setLayout(new BorderLayout(12, 12));

        JPanel form = new JPanel(new GridLayout(4, 2, 10, 10));
        form.setBackground(PANEL_WHITE);
        form.setBorder(new EmptyBorder(16, 16, 8, 16));

        JComboBox<String> floorSelect = new JComboBox<>();
        for (int f = 1; f <= floorCount; f++) {
            floorSelect.addItem("Floor " + f);
        }
        int currentFilter = getSelectedFloorFilter();
        if (currentFilter != -1) {
            floorSelect.setSelectedItem("Floor " + currentFilter);
        }

        JComboBox<VehicleType> typeSelect = new JComboBox<>(VehicleType.values());
        typeSelect.setRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> list, Object value, int index,
                                                          boolean isSelected, boolean cellHasFocus) {
                super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
                if (value instanceof VehicleType) {
                    setText(((VehicleType) value).label);
                }
                return this;
            }
        });

        JSpinner countSpinner = new JSpinner(new SpinnerNumberModel(1, 1, 20, 1));
        JLabel freeInfoLbl = new JLabel("-");

        Runnable updateFreeInfo = () -> {
            if (floorSelect.getSelectedItem() == null || typeSelect.getSelectedItem() == null) {
                freeInfoLbl.setText("-");
                return;
            }
            int fNum = Integer.parseInt(floorSelect.getSelectedItem().toString().replace("Floor ", "").trim());
            VehicleType t = (VehicleType) typeSelect.getSelectedItem();
            long freeCount = slots.stream()
                    .filter(s -> s.floor == fNum && s.supported == t && s.status == SlotStatus.AVAILABLE)
                    .count();
            long totalCount = slots.stream()
                    .filter(s -> s.floor == fNum && s.supported == t)
                    .count();
            freeInfoLbl.setText(freeCount + " free / " + totalCount + " total");
        };
        floorSelect.addActionListener(e -> updateFreeInfo.run());
        typeSelect.addActionListener(e -> updateFreeInfo.run());
        updateFreeInfo.run();

        form.add(new JLabel("Select Floor:"));
        form.add(floorSelect);
        form.add(new JLabel("Slot Type:"));
        form.add(typeSelect);
        form.add(new JLabel("Number of Slots:"));
        form.add(countSpinner);
        form.add(new JLabel("Available Now:"));
        form.add(freeInfoLbl);

        JButton addFloorBtn = styledButton("+ Add Floor", new Color(79, 70, 229));
        addFloorBtn.addActionListener(e -> {
            int nextFloor = floorCount + 1;
            if (promptAndAddFloor(nextFloor)) {
                floorSelect.addItem("Floor " + nextFloor);
                floorSelect.setSelectedItem("Floor " + nextFloor);
                updateFreeInfo.run();
            }
        });

        JButton addBtn = styledButton("Add Slots", PURPLE_PRIMARY);
        addBtn.addActionListener(e -> {
            if (floorSelect.getSelectedItem() == null) return;
            int fNum = Integer.parseInt(floorSelect.getSelectedItem().toString().replace("Floor ", "").trim());
            VehicleType t = (VehicleType) typeSelect.getSelectedItem();
            int count = (Integer) countSpinner.getValue();
            addSlotsToFloor(fNum, t, count);
            updateFreeInfo.run();
        });

        JButton removeBtn = styledButton("Remove Slots", new Color(185, 28, 28));
        removeBtn.addActionListener(e -> {
            if (floorSelect.getSelectedItem() == null) return;
            int fNum = Integer.parseInt(floorSelect.getSelectedItem().toString().replace("Floor ", "").trim());
            VehicleType t = (VehicleType) typeSelect.getSelectedItem();
            int count = (Integer) countSpinner.getValue();
            int removed = removeSlotsFromFloor(fNum, t, count);
            if (removed == 0) {
                JOptionPane.showMessageDialog(dialog,
                        "No available " + t.label + " slots on Floor " + fNum + " to remove.\n(Occupied slots cannot be removed.)",
                        "Cannot Remove", JOptionPane.WARNING_MESSAGE);
            } else if (removed < count) {
                JOptionPane.showMessageDialog(dialog,
                        "Removed " + removed + " available " + t.label + " slot(s) from Floor " + fNum + ".\n(Requested " + count + ", but the rest are occupied or unavailable.)",
                        "Partially Removed", JOptionPane.INFORMATION_MESSAGE);
            }
            updateFreeInfo.run();
        });

        JButton closeBtn = new JButton("Close");
        closeBtn.addActionListener(e -> dialog.dispose());

        JPanel south = new JPanel(new FlowLayout(FlowLayout.CENTER, 8, 8));
        south.setBackground(PANEL_WHITE);
        south.add(addFloorBtn);
        south.add(addBtn);
        south.add(removeBtn);
        south.add(closeBtn);

        dialog.add(form, BorderLayout.CENTER);
        dialog.add(south, BorderLayout.SOUTH);
        dialog.setVisible(true);
    }

    private void addSlotsToFloor(int targetFloor, VehicleType type, int count) {
        int counter = floorSlotCounters.getOrDefault(targetFloor, 0);
        for (int i = 0; i < count; i++) {
            counter++;
            slots.add(new ParkingSlot(targetFloor, counter, type));
        }
        floorSlotCounters.put(targetFloor, counter);
        statusLabel.setText("Added +" + count + " " + type.label + " slot(s) to Floor " + targetFloor + ".");
        refreshGrid();
    }

    private int removeSlotsFromFloor(int targetFloor, VehicleType type, int count) {
        int removed = 0;
        for (int i = slots.size() - 1; i >= 0 && removed < count; i--) {
            ParkingSlot s = slots.get(i);
            if (s.floor == targetFloor && s.supported == type && s.status == SlotStatus.AVAILABLE) {
                slots.remove(i);
                removed++;
            }
        }
        if (removed > 0) {
            statusLabel.setText("Removed " + removed + " " + type.label + " slot(s) from Floor " + targetFloor + ".");
            refreshGrid();
        }
        return removed;
    }

    private void runStartupSetupDialog() {
        JDialog floorAsk = new JDialog(this, "Parking Setup — Floors", true);
        floorAsk.setSize(340, 175);
        floorAsk.setLocationRelativeTo(this);
        floorAsk.setLayout(new BorderLayout(12, 12));

        JPanel panel = new JPanel(new GridLayout(2, 2, 10, 10));
        panel.setBackground(PANEL_WHITE);
        panel.setBorder(new EmptyBorder(16, 16, 8, 16));
        JSpinner floorsSpinner = new JSpinner(new SpinnerNumberModel(2, 1, 20, 1));
        panel.add(new JLabel("How many floors?"));
        panel.add(floorsSpinner);
        panel.add(new JLabel("Next step:"));
        panel.add(new JLabel("Set Bike & Car per floor"));

        JButton nextBtn = styledButton("Next", PURPLE_PRIMARY);
        final int[] chosenFloors = { -1 };
        nextBtn.addActionListener(e -> {
            chosenFloors[0] = (Integer) floorsSpinner.getValue();
            floorAsk.dispose();
        });

        JPanel south = new JPanel(new FlowLayout(FlowLayout.CENTER));
        south.setBackground(PANEL_WHITE);
        south.add(nextBtn);

        floorAsk.add(panel, BorderLayout.CENTER);
        floorAsk.add(south, BorderLayout.SOUTH);
        floorAsk.setVisible(true);

        if (chosenFloors[0] <= 0) {
            addFloor(defaultBikeSlots, defaultCarSlots);
            addFloor(defaultBikeSlots, defaultCarSlots);
        } else {
            for (int f = 1; f <= chosenFloors[0]; f++) {
                boolean added = promptAndAddFloor(f);
                if (!added) {
                    addFloor(defaultBikeSlots, defaultCarSlots);
                }
            }
        }

        statusLabel.setText("Initialized " + floorCount + " floor(s) with " + slots.size() + " slots.");
        refreshGrid();
    }

    private boolean promptAndAddFloor(int nextFloorNumber) {
        JDialog dialog = new JDialog(this, "Setup Floor " + nextFloorNumber, true);
        dialog.setSize(360, 220);
        dialog.setLocationRelativeTo(this);
        dialog.setLayout(new BorderLayout(12, 12));

        JPanel form = new JPanel(new GridLayout(3, 2, 10, 10));
        form.setBackground(PANEL_WHITE);
        form.setBorder(new EmptyBorder(16, 16, 8, 16));

        JSpinner bikeSpinner = new JSpinner(new SpinnerNumberModel(defaultBikeSlots, 0, 30, 1));
        JSpinner carSpinner = new JSpinner(new SpinnerNumberModel(defaultCarSlots, 0, 30, 1));
        JLabel totalLbl = new JLabel((defaultBikeSlots + defaultCarSlots) + " slots");

        Runnable recalc = () -> {
            int b = (Integer) bikeSpinner.getValue();
            int c = (Integer) carSpinner.getValue();
            totalLbl.setText((b + c) + " slots");
        };
        bikeSpinner.addChangeListener(e -> recalc.run());
        carSpinner.addChangeListener(e -> recalc.run());

        form.add(new JLabel("Floor " + nextFloorNumber + " Bike slots:"));
        form.add(bikeSpinner);
        form.add(new JLabel("Floor " + nextFloorNumber + " Car slots:"));
        form.add(carSpinner);
        form.add(new JLabel("Floor total:"));
        form.add(totalLbl);

        final boolean[] saved = { false };
        JButton saveBtn = styledButton("Save Floor " + nextFloorNumber, PURPLE_DEEP);
        saveBtn.addActionListener(e -> {
            int b = (Integer) bikeSpinner.getValue();
            int c = (Integer) carSpinner.getValue();
            if (b + c <= 0) {
                JOptionPane.showMessageDialog(dialog, "Enter at least 1 bike or car slot for Floor " + nextFloorNumber + ".");
                return;
            }
            defaultBikeSlots = b;
            defaultCarSlots = c;
            addFloor(b, c);
            saved[0] = true;
            dialog.dispose();
        });

        JPanel south = new JPanel(new FlowLayout(FlowLayout.CENTER));
        south.setBackground(PANEL_WHITE);
        south.add(saveBtn);

        dialog.add(form, BorderLayout.CENTER);
        dialog.add(south, BorderLayout.SOUTH);
        dialog.setVisible(true);
        return saved[0];
    }

    private void addFloor(int bikeSlots, int carSlots) {
        floorCount++;
        int counter = 0;
        for (int i = 0; i < bikeSlots; i++) {
            counter++;
            slots.add(new ParkingSlot(floorCount, counter, VehicleType.TWO_WHEELER));
        }
        for (int i = 0; i < carSlots; i++) {
            counter++;
            slots.add(new ParkingSlot(floorCount, counter, VehicleType.FOUR_WHEELER));
        }
        floorSlotCounters.put(floorCount, counter);

        String selected = (String) floorFilterBox.getSelectedItem();
        floorFilterBox.removeAllItems();
        floorFilterBox.addItem("All Floors");
        for (int f = 1; f <= floorCount; f++) {
            floorFilterBox.addItem("Floor " + f);
        }
        if (selected != null) {
            floorFilterBox.setSelectedItem(selected);
        }
        statusLabel.setText("Added Floor " + floorCount + " (" + bikeSlots + " Bike, " + carSlots + " Car).");
        refreshGrid();
    }

    private int getSelectedFloorFilter() {
        Object sel = floorFilterBox.getSelectedItem();
        if (sel == null || "All Floors".equals(sel.toString())) return -1;
        return Integer.parseInt(sel.toString().replace("Floor ", "").trim());
    }

    private JButton styledButton(String text, Color bg) {
        JButton btn = new JButton(text);
        btn.setBackground(bg);
        btn.setForeground(Color.WHITE);
        btn.setFocusPainted(false);
        btn.setFont(new Font("SansSerif", Font.BOLD, 13));
        return btn;
    }

    private String formatDuration(LocalDateTime entry) {
        long totalSec = Math.max(0, Duration.between(entry, LocalDateTime.now()).getSeconds());
        long hrs = totalSec / 3600;
        long mins = (totalSec % 3600) / 60;
        long secs = totalSec % 60;
        return String.format("%02d:%02d:%02d", hrs, mins, secs);
    }

    private void handlePark() {
        String plate = plateField.getText().trim().toUpperCase();
        VehicleType type = (VehicleType) typeBox.getSelectedItem();
        int targetFloor = getSelectedFloorFilter();
        try {
            if (plate.isEmpty()) throw new IllegalArgumentException("Enter a vehicle plate number.");
            if (active.containsKey(plate)) throw new ParkingFullException(plate + " is already parked.");

            for (ParkingSlot s : slots) {
                if (targetFloor != -1 && s.floor != targetFloor) continue;
                if (s.status == SlotStatus.AVAILABLE && s.supported == type) {
                    parkInSlot(s, plate, type);
                    return;
                }
            }
            if (targetFloor != -1) {
                for (ParkingSlot s : slots) {
                    if (s.status == SlotStatus.AVAILABLE && s.supported == type) {
                        parkInSlot(s, plate, type);
                        return;
                    }
                }
            }
            throw new ParkingFullException("No free " + type.label + " slots left.");
        } catch (Exception ex) {
            JOptionPane.showMessageDialog(this, ex.getMessage(), "Parking Alert", JOptionPane.WARNING_MESSAGE);
            statusLabel.setText("Error: " + ex.getMessage());
        }
    }

    private void parkInSlot(ParkingSlot s, String plate, VehicleType type) {
        LocalDateTime now = LocalDateTime.now();
        s.vehicle = new Vehicle(plate, type, now);
        s.status = SlotStatus.OCCUPIED;
        active.put(plate, s);
        statusLabel.setText("Parked " + plate + " at " + s.id + " at " + now.format(TIME_FMT) + ".");
        plateField.setText("");
        refreshGrid();
    }

    private void handleExit() {
        String plate = plateField.getText().trim().toUpperCase();
        try {
            ParkingSlot s = active.get(plate);
            if (s == null) throw new VehicleNotFoundException("Vehicle " + plate + " not found.");

            String elapsed = formatDuration(s.vehicle.entry);
            long mins = Math.max(1, Duration.between(s.vehicle.entry, LocalDateTime.now()).toMinutes());
            long hours = (mins + 59) / 60;
            double fee = hours * s.vehicle.type.hourlyRate;

            boolean paid = showPaymentQRDialog(plate, s.id, elapsed, hours, fee);
            if (!paid) {
                statusLabel.setText("Payment cancelled for " + plate + ". Slot remains occupied.");
                return;
            }

            active.remove(plate);
            revenue += fee;
            s.status = SlotStatus.AVAILABLE;
            s.vehicle = null;

            revenueLabel.setText(String.format("Revenue: Rs. %.2f", revenue));
            statusLabel.setText(String.format("Paid & exited %s (%s) | Fee: Rs. %.2f", plate, elapsed, fee));
            plateField.setText("");
            refreshGrid();
        } catch (Exception ex) {
            JOptionPane.showMessageDialog(this, ex.getMessage(), "Exit Alert", JOptionPane.ERROR_MESSAGE);
            statusLabel.setText("Error: " + ex.getMessage());
        }
    }

    private BufferedImage loadQRImage() {
        try (InputStream in = getClass().getResourceAsStream("/payment_qr.jpg")) {
            if (in != null) {
                return ImageIO.read(in);
            }
        } catch (IOException ignored) {
        }

        String[] fallbackPaths = {
            "payment_qr.jpg",
            "src/payment_qr.jpg",
            "src/parking/payment_qr.jpg"
        };
        for (String path : fallbackPaths) {
            File f = new File(path);
            if (f.exists()) {
                try {
                    return ImageIO.read(f);
                } catch (IOException ignored) {
                }
            }
        }
        return null;
    }

    private boolean showPaymentQRDialog(String plate, String slotId, String elapsed, long billedHours, double fee) {
        JDialog dialog = new JDialog(this, "Scan QR to Pay Parking Fee", true);
        dialog.setSize(370, 480);
        dialog.setLocationRelativeTo(this);
        dialog.setLayout(new BorderLayout(10, 10));

        JPanel content = new JPanel(new BorderLayout(8, 8));
        content.setBorder(new EmptyBorder(14, 14, 14, 14));
        content.setBackground(Color.WHITE);

        JLabel header = new JLabel(
                String.format("<html><center>%s | %s<br/>Time: %s (%d hr) — <b>Rs. %.2f</b></center></html>",
                        slotId, plate, elapsed, billedHours, fee),
                SwingConstants.CENTER
        );
        header.setFont(new Font("SansSerif", Font.BOLD, 14));
        header.setForeground(TEXT_DARK);

        JLabel qrLabel = new JLabel("", SwingConstants.CENTER);
        BufferedImage qrImg = loadQRImage();
        if (qrImg != null) {
            Image scaled = qrImg.getScaledInstance(240, 240, Image.SCALE_SMOOTH);
            qrLabel.setIcon(new ImageIcon(scaled));
        } else {
            qrLabel.setText("<html><center>Place <b>payment_qr.jpg</b> in<br/>ParkingGUI project folder</center></html>");
        }

        final boolean[] paidFlag = { false };
        JButton confirmBtn = styledButton("Payment Received", PURPLE_PRIMARY);
        confirmBtn.addActionListener(e -> {
            paidFlag[0] = true;
            dialog.dispose();
        });

        JButton cancelBtn = new JButton("Cancel");
        cancelBtn.addActionListener(e -> dialog.dispose());

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.CENTER, 10, 0));
        buttons.setOpaque(false);
        buttons.add(confirmBtn);
        buttons.add(cancelBtn);

        content.add(header, BorderLayout.NORTH);
        content.add(qrLabel, BorderLayout.CENTER);
        content.add(buttons, BorderLayout.SOUTH);

        dialog.setContentPane(content);
        dialog.setVisible(true);
        return paidFlag[0];
    }

    private void updateFloorSummary() {
        int total = slots.size();
        long occupied = slots.stream().filter(s -> s.status == SlotStatus.OCCUPIED).count();
        floorSummaryLabel.setText("Floors: " + floorCount + " | Free: " + (total - occupied) + "/" + total);
    }

    private void refreshGrid() {
        updateFloorSummary();
        int targetFloor = getSelectedFloorFilter();

        gridPanel.removeAll();
        for (ParkingSlot s : slots) {
            if (targetFloor != -1 && s.floor != targetFloor) continue;

            JPanel card = new JPanel(new GridLayout(4, 1));
            boolean free = s.status == SlotStatus.AVAILABLE;
            card.setPreferredSize(new Dimension(200, 125));
            card.setBackground(free ? FREE_BG : OCC_BG);
            card.setBorder(new CompoundBorder(
                    new LineBorder(free ? FREE_BORDER : OCC_BORDER, 2, true),
                    new EmptyBorder(6, 10, 6, 10)
            ));

            JLabel idLbl = new JLabel(s.id + "  (" + s.supported.label + ")", SwingConstants.LEFT);
            idLbl.setForeground(TEXT_DARK);
            idLbl.setFont(new Font("SansSerif", Font.BOLD, 14));

            JLabel stLbl = new JLabel("Status: " + s.status, SwingConstants.LEFT);
            stLbl.setForeground(free ? new Color(5, 150, 105) : PURPLE_DEEP);
            stLbl.setFont(new Font("SansSerif", Font.BOLD, 12));

            JLabel vehLbl = new JLabel("Vehicle: " + (free ? "-" : s.vehicle.plate), SwingConstants.LEFT);
            vehLbl.setForeground(TEXT_DARK);

            String timerText = free
                    ? "Timer: --:--:--"
                    : "In: " + s.vehicle.entry.format(TIME_FMT) + " (" + formatDuration(s.vehicle.entry) + ")";
            JLabel timeLbl = new JLabel(timerText, SwingConstants.LEFT);
            timeLbl.setForeground(TEXT_MUTED);
            timeLbl.setFont(new Font("Monospaced", Font.PLAIN, 12));

            card.add(idLbl);
            card.add(stLbl);
            card.add(vehLbl);
            card.add(timeLbl);
            gridPanel.add(card);
        }
        gridPanel.revalidate();
        gridPanel.repaint();
    }

    static class GradientPanel extends JPanel {
        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            Graphics2D g2 = (Graphics2D) g;
            GradientPaint gp = new GradientPaint(
                    0, 0, BG_TOP,
                    getWidth(), getHeight(), BG_BOTTOM
            );
            g2.setPaint(gp);
            g2.fillRect(0, 0, getWidth(), getHeight());
        }
    }

    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> new ParkingGUI().setVisible(true));
    }
}
