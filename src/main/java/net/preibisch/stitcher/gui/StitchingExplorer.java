/*-
 * #%L
 * Multiview stitching of large datasets.
 * %%
 * Copyright (C) 2025 Ding Lab at UT Dallas.
 * %%
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as
 * published by the Free Software Foundation, either version 2 of the
 * License, or (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public
 * License along with this program.  If not, see
 * <http://www.gnu.org/licenses/gpl-2.0.html>.
 * #L%
 */
package net.preibisch.stitcher.gui;

import java.awt.*;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.net.URI;

import javax.swing.*;
import javax.swing.border.EmptyBorder;

import ij.ImageJ;
import mpicbg.spim.data.sequence.ViewId;
import net.preibisch.mvrecon.fiji.plugin.util.MultiWindowLayoutHelper;
import net.preibisch.mvrecon.fiji.spimdata.SpimData2;
import net.preibisch.mvrecon.fiji.spimdata.XmlIoSpimData2;
import net.preibisch.mvrecon.fiji.spimdata.explorer.FilteredAndGroupedExplorer;
import net.preibisch.mvrecon.fiji.spimdata.explorer.SelectedViewDescriptionListener;
import net.preibisch.mvrecon.fiji.spimdata.explorer.ViewSetupExplorer;
import net.preibisch.mvrecon.fiji.spimdata.explorer.popup.FusionPopup;
import net.preibisch.stitcher.input.GenerateSpimData;
import net.preibisch.stitcher.plugin.Pipeline;

public class StitchingExplorer< AS extends SpimData2 > extends FilteredAndGroupedExplorer< AS >
{

    private AS data;
    private URI xml;
    private XmlIoSpimData2 io;
    private Mode currentMode;

    private JButton bStitching, bMV;
    private JTextField timepointField;
    private JTextField angleField;
    private JCheckBox groupChannelsCheckBox;
    private JCheckBox groupIlluminationsCheckBox;

    public enum Mode{
        STITCHING
    }


    public StitchingExplorer( final AS data, final URI xml, final XmlIoSpimData2 io )
    {
        this.data = data;
        this.xml = xml;
        this.io = io;
        currentMode = Mode.STITCHING;

        // Set UI defaults for white background
        UIManager.put("Panel.background", Color.WHITE);
        UIManager.put("Button.background", Color.WHITE);
        UIManager.put("Button.select", Color.WHITE);
        UIManager.put("Slider.background", Color.WHITE);

        // Create the StitchingExplorerPanel first
        panel = new StitchingExplorerPanel< AS >( this, data, xml, io , true);

        // Debug information
        System.out.println("=== StitchingExplorer Debug Info ===");
        System.out.println("panel created: " + (panel != null));
        System.out.println("panel.table exists: " + (panel != null && panel.table != null));
        if (panel != null && panel.table != null) {
            System.out.println("table row count: " + panel.table.getRowCount());
            System.out.println("table column count: " + panel.table.getColumnCount());
        }
        System.out.println("===================================");

        frame = new JFrame( "Explorer" );
        frame.setDefaultCloseOperation(JFrame.DO_NOTHING_ON_CLOSE);

        // Main container
        JPanel mainPanel = new JPanel(new BorderLayout());
        mainPanel.setBackground(Color.WHITE);

        // ============ Top Panel: Title and XML path ============
        JPanel topPanel = createTopPanel();

        // ============ Center Panel: Table (left) + Transform controls (right) ============
        JPanel centerPanel = createCenterPanel();

        // ============ Bottom Panel: Action buttons ============
        JPanel bottomPanel = createBottomPanel();

        // Assemble
        mainPanel.add(topPanel, BorderLayout.NORTH);
        mainPanel.add(centerPanel, BorderLayout.CENTER);
        mainPanel.add(bottomPanel, BorderLayout.SOUTH);

        frame.add(mainPanel);
        frame.setMinimumSize(new Dimension(800, 500));

        frame.addWindowListener(
                new WindowAdapter()
                {
                    @Override
                    public void windowClosing( WindowEvent evt )
                    {
                        quit();
                    }
                });

        frame.pack();
        frame.setVisible( true );

        // move explorer window and log to initial positions
        MultiWindowLayoutHelper.moveToScreenFraction( frame, ViewSetupExplorer.xPos, ViewSetupExplorer.yPos );
        MultiWindowLayoutHelper.moveToScreenFraction( MultiWindowLayoutHelper.getIJLogWindow(), ViewSetupExplorer.xPosLog, ViewSetupExplorer.yPosLog );

        // set the initial focus to the table
        panel.table.requestFocus();
    }

    private JPanel createTopPanel() {
        JPanel topPanel = new JPanel(new BorderLayout());
        topPanel.setBackground(Color.WHITE);

        // Title
        JLabel titleLabel = new JLabel("Explorer");
        titleLabel.setFont(new Font("Arial", Font.BOLD, 20));
        titleLabel.setHorizontalAlignment(JLabel.CENTER);
        titleLabel.setBorder(new EmptyBorder(5, 0, 5, 0));

        // XML path (dynamic)
//        String xmlText = xml != null ? "XML: " + xml.toString() : "XML: Not specified";
//        JLabel xmlLabel = new JLabel(xmlText);
//        xmlLabel.setBorder(new EmptyBorder(2, 5, 5, 5));

        topPanel.add(titleLabel, BorderLayout.NORTH);
//        topPanel.add(xmlLabel, BorderLayout.CENTER);

        return topPanel;
    }

    private JPanel createCenterPanel() {
        JPanel centerPanel = new JPanel(new BorderLayout());
        centerPanel.setBorder(new EmptyBorder(5, 10, 15, 10));
        centerPanel.setBackground(Color.WHITE);

        // ============ Left Panel: The entire StitchingExplorerPanel ============
        JPanel leftPanel = new JPanel(new BorderLayout());
        leftPanel.setBorder(BorderFactory.createTitledBorder("Table View"));
        leftPanel.setBackground(Color.WHITE);

        // Add the entire StitchingExplorerPanel (which contains the table and controls)
        if (panel != null) {
            panel.setBackground(Color.WHITE);
            leftPanel.add(panel, BorderLayout.CENTER);
            System.out.println("StitchingExplorerPanel added to left panel");
        } else {
            JLabel errorLabel = new JLabel("No panel available", JLabel.CENTER);
            errorLabel.setForeground(Color.RED);
            leftPanel.add(errorLabel, BorderLayout.CENTER);
            System.out.println("ERROR: No panel available!");
        }

        // ============ Right Panel: Transform Controls ============
        JPanel rightPanel = new JPanel(new BorderLayout());
        rightPanel.setBorder(BorderFactory.createTitledBorder("Move / Transform Views"));
        rightPanel.setBackground(Color.WHITE);

        // Create transform panel with empty selection initially
        final TranslateGroupManuallyPanel transformPanel = new TranslateGroupManuallyPanel(
                data,
                new java.util.ArrayList<ViewId>(), // Start with empty selection
                panel != null ? panel.bdvPopup() : null,
                frame
        );

        // Register TranslateGroupManuallyPanel as a listener
        // It will automatically receive selection updates from the table!
        if (panel != null) {
            // Need to cast because TranslateGroupManuallyPanel implements
            // SelectedViewDescriptionListener<AbstractSpimData<?>>
            // but panel expects SelectedViewDescriptionListener<AS>
            @SuppressWarnings("unchecked")
            SelectedViewDescriptionListener<AS> listener =
                    (SelectedViewDescriptionListener<AS>)(SelectedViewDescriptionListener<?>) transformPanel;
            panel.addListener(listener);
            System.out.println("TranslateGroupManuallyPanel registered as listener");
        }

        // Set white background for all components
        setAllComponentsBackground(transformPanel, Color.WHITE);

        rightPanel.add(transformPanel, BorderLayout.CENTER);

        // ============ Create Split Pane ============
        JSplitPane splitPane = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, leftPanel, rightPanel);
        splitPane.setResizeWeight(0.6);
        splitPane.setDividerSize(5);
        splitPane.setBorder(null);
        splitPane.setContinuousLayout(true);
        splitPane.setBackground(Color.WHITE);

        centerPanel.add(splitPane, BorderLayout.CENTER);

        // Set divider location after frame is displayed (using pixel value)
        SwingUtilities.invokeLater(() -> {
            int width = frame.getWidth();
            splitPane.setDividerLocation((int)(width * 0.5)); // 50% of width for left panel
        });

        // ============ 底部一行：Timepoint / Angle + Group 复选框 ============
        JPanel controlsRow = new JPanel(new BorderLayout());
        controlsRow.setBackground(Color.WHITE);
        controlsRow.setBorder(new EmptyBorder(10, 0, 0, 0)); // 和上面留一点空隙

        // 左侧：Timepoint / Angle
        JPanel tpAnglePanel = new JPanel();
        tpAnglePanel.setBackground(Color.WHITE);
        tpAnglePanel.setLayout(new GridBagLayout());
        GridBagConstraints gbc = new GridBagConstraints();
        gbc.insets = new Insets(2, 2, 2, 8);
        gbc.anchor = GridBagConstraints.WEST;

        timepointField = new JTextField("0", 6);
        angleField     = new JTextField("0", 6);
        timepointField.setHorizontalAlignment(JTextField.LEFT);
        angleField.setHorizontalAlignment(JTextField.LEFT);

//        gbc.gridx = 0; gbc.gridy = 0;
//        tpAnglePanel.add(new JLabel("Timepoint:"), gbc);
//        gbc.gridx = 1;
//        tpAnglePanel.add(timepointField, gbc);
//
//        gbc.gridx = 0; gbc.gridy = 1;
//        tpAnglePanel.add(new JLabel("Angle:"), gbc);
//        gbc.gridx = 1;
//        tpAnglePanel.add(angleField, gbc);

        controlsRow.add(tpAnglePanel, BorderLayout.WEST);

//        // 右侧：Group Channels / Group Illuminationses
//        JPanel groupPanel = new JPanel();
//        groupPanel.setBackground(Color.WHITE);
//        groupPanel.setLayout(new BoxLayout(groupPanel, BoxLayout.Y_AXIS));

//        groupChannelsCheckBox = new JCheckBox("Group Channels");
//        groupIlluminationsCheckBox = new JCheckBox("Group Illuminationses");
//        groupChannelsCheckBox.setBackground(Color.WHITE);
//        groupIlluminationsCheckBox.setBackground(Color.WHITE);

//        groupPanel.add(groupChannelsCheckBox);
//        groupPanel.add(Box.createVerticalStrut(6));
//        groupPanel.add(groupIlluminationsCheckBox);

//        controlsRow.add(groupPanel, BorderLayout.EAST);

        // 把这行加到 splitPane 下面
        centerPanel.add(controlsRow, BorderLayout.SOUTH);

        // 设置分割条初始位置
        SwingUtilities.invokeLater(() -> splitPane.setDividerLocation(0.5));

        return centerPanel;
    }


    private JPanel createBottomPanel() {
        JPanel bottomPanel = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        bottomPanel.setBackground(Color.WHITE);
        bottomPanel.setBorder(new EmptyBorder(10, 10, 15, 10));

        JButton displayButton = createBlueButton("Display");
        JButton fusionButton = createBlueButton("Image Fusion");

        displayButton.addActionListener(e -> {
            displayInBDV();
        });

        fusionButton.addActionListener(e -> {
            showFusionOptionsDialog();
        });

        bottomPanel.add(displayButton);
        bottomPanel.add(fusionButton);

        return bottomPanel;
    }

    private JButton createBlueButton(String text) {
        JButton button = new JButton(text);

        button.setBackground(new Color(0x007AFF));    // 蓝底
        button.setForeground(Color.WHITE);            // 白字

        button.setFocusPainted(false);
        button.setBorderPainted(false);
        button.setOpaque(true);

        button.setFont(new Font("Calibri", Font.PLAIN, 15));
        button.setPreferredSize(new Dimension(90, 25));

        button.setBorder(BorderFactory.createEmptyBorder(6, 16, 6, 16));

        // 圆角按钮：自定义 painter
        button.setUI(new javax.swing.plaf.basic.BasicButtonUI() {
            @Override
            public void paint(Graphics g, JComponent c) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

                // 背景圆角矩形
                g2.setColor(button.getBackground());
                g2.fillRoundRect(0, 0, c.getWidth(), c.getHeight(), 12, 12);

                // 绘制文本
                FontMetrics fm = g.getFontMetrics();
                int x = (c.getWidth() - fm.stringWidth(text)) / 2;
                int y = (c.getHeight() + fm.getAscent() - fm.getDescent()) / 2;
                g2.setColor(button.getForeground());
                g2.drawString(text, x, y);

                g2.dispose();
            }
        });

        return button;
    }
    /**
     * Display selected views in BigDataViewer
     */
    private void displayInBDV() {
        if (panel == null) {
            System.err.println("Cannot display: panel is null");
            return;
        }

        try {
            if (panel.bdvPopup() == null) {
                System.err.println("Cannot display: bdvPopup is null");
                return;
            }

            if (!panel.bdvPopup().bdvRunning()) {
                // BDV not running, create it
                System.out.println("Creating BDV...");

                // Cast to StitchingExplorerPanel to access linkOverlay
                if (panel instanceof StitchingExplorerPanel) {
                    StitchingExplorerPanel<?> stitchingPanel = (StitchingExplorerPanel<?>) panel;
                    panel.bdvPopup().bdv = net.preibisch.stitcher.gui.popup.BDVPopupStitching.createBDV(
                            stitchingPanel,
                            stitchingPanel.linkOverlay
                    );
                    System.out.println("BDV created successfully");
                } else {
                    System.err.println("Panel is not a StitchingExplorerPanel");
                }
            } else {
                // BDV already running, bring to front
                if (panel.bdvPopup().bdv != null && panel.bdvPopup().bdv.getViewerFrame() != null) {
                    panel.bdvPopup().bdv.getViewerFrame().toFront();
                    panel.bdvPopup().bdv.getViewerFrame().requestFocus();
                    System.out.println("BDV window brought to front");
                }
            }
        } catch (Exception ex) {
            System.err.println("Error displaying in BDV: " + ex.getMessage());
            ex.printStackTrace();
        }
    }

    /**
     * Display fused image in BigDataViewer (fusion mode)
     */
    private void displayFusedInBDV() {
        if (panel == null) {
            System.err.println("Cannot display fusion: panel is null");
            return;
        }

        try {
            // First, ensure BDV is open
            if (panel.bdvPopup() == null) {
                System.err.println("Cannot display fusion: bdvPopup is null");
                return;
            }

            // Create BDV if not running
            if (!panel.bdvPopup().bdvRunning()) {
                System.out.println("Creating BDV for fusion display...");

                if (panel instanceof StitchingExplorerPanel) {
                    StitchingExplorerPanel<?> stitchingPanel = (StitchingExplorerPanel<?>) panel;
                    panel.bdvPopup().bdv = net.preibisch.stitcher.gui.popup.BDVPopupStitching.createBDV(
                            stitchingPanel,
                            stitchingPanel.linkOverlay
                    );
                    System.out.println("BDV created for fusion");
                } else {
                    System.err.println("Panel is not a StitchingExplorerPanel");
                    return;
                }
            }

            // Set BDV to FUSED mode
            if (panel.bdvPopup().bdv != null) {
                System.out.println("Setting BDV to FUSED mode...");
                StitchingExplorerPanel.setFusedModeSimple(panel.bdvPopup().bdv, data);

                // Bring window to front
                if (panel.bdvPopup().bdv.getViewerFrame() != null) {
                    panel.bdvPopup().bdv.getViewerFrame().toFront();
                    panel.bdvPopup().bdv.getViewerFrame().requestFocus();
                }

                System.out.println("Fused image displayed in BDV");
            }

        } catch (Exception ex) {
            System.err.println("Error displaying fused image: " + ex.getMessage());
            ex.printStackTrace();
        }
    }

    /**
     * Show fusion options dialog
     */
    private void showFusionOptionsDialog() {
        // Create options dialog
        String[] options = {
                "Display Fused in BDV",
                "Export Fused Images",
                "Cancel"
        };

        int choice = javax.swing.JOptionPane.showOptionDialog(
                frame,
                "Choose fusion option:",
                "Image Fusion",
                javax.swing.JOptionPane.DEFAULT_OPTION,
                javax.swing.JOptionPane.PLAIN_MESSAGE,
                null,
                options,
                options[0]
        );

        switch (choice) {
            case 0: // Display Fused in BDV
                displayFusedInBDV();
                break;
            case 1: // Export Fused Images
                exportFusedImages();
                break;
            default: // Cancel or closed
                System.out.println("Fusion cancelled");
                break;
        }
    }

    /**
     * Export fused images to file
     */
    private void exportFusedImages() {
        if (panel == null) {
            System.err.println("Cannot export fused images: panel is null");
            return;
        }

        try {
            // Get FusionPopup and execute it
            FusionPopup fusionPopup =
                    new FusionPopup();

            fusionPopup.setExplorerWindow(panel);
            fusionPopup.doClick();

            System.out.println("Opening fusion export dialog");
        } catch (Exception ex) {
            System.err.println("Error opening fusion dialog: " + ex.getMessage());
            ex.printStackTrace();
        }
    }

    /**
     * Recursively set background color for all components including sliders
     */
    private void setAllComponentsBackground(Container container, Color color) {
        container.setBackground(color);

        for (Component comp : container.getComponents()) {
            comp.setBackground(color);

            if (comp instanceof javax.swing.JSlider) {
                ((javax.swing.JSlider) comp).setBackground(color);
            }

            if (comp instanceof Container) {
                setAllComponentsBackground((Container) comp, color);
            }
        }
    }

    public void updateButtons()
    {
        if ( currentMode == Mode.STITCHING )
        {
            bStitching.setForeground( Color.RED );
            bStitching.setFont( bStitching.getFont().deriveFont( Font.BOLD ) );
            bMV.setForeground( Color.BLACK );
            bMV.setFont( bMV.getFont().deriveFont( Font.PLAIN ) );
        }
        else
        {
            bMV.setForeground( Color.RED );
            bMV.setFont( bMV.getFont().deriveFont( Font.BOLD ) );
            bStitching.setForeground( Color.BLACK );
            bStitching.setFont( bStitching.getFont().deriveFont( Font.PLAIN ) );
        }
    }

    public void quit()
    {
        // close BDV if open
        try
        {
            new Thread(() -> {
                if ( panel.bdvPopup().bdvRunning() )
                    panel.bdvPopup().closeBDV();
            }).start();
        }
        catch( Exception e ) {};

        for ( final SelectedViewDescriptionListener< AS > l : panel.getListeners() )
            l.quit();

        panel.getListeners().clear();

        frame.setVisible( false );
        frame.dispose();

        StitchingExplorerPanel.currentInstance = null;

        // by default go back to the LoadParseQuery window now
        new Pipeline().run();
    }


    public static void main( String[] args )
    {
        new ImageJ();
        new StitchingExplorer<>( SpimData2.convert( GenerateSpimData.grid3x2()), null, null );
    }
}