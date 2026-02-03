/*-
 * #%L
 * Multiview stitching of MIP Images.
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
import java.awt.event.WindowEvent;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.swing.*;
import javax.swing.event.ChangeListener;

import com.google.common.base.Strings;

import bdv.SpimSource;
import bdv.tools.transformation.TransformedSource;
import bdv.viewer.Source;
import bdv.viewer.state.SourceState;
import mpicbg.spim.data.generic.AbstractSpimData;
import mpicbg.spim.data.generic.sequence.BasicViewDescription;
import mpicbg.spim.data.generic.sequence.BasicViewSetup;
import mpicbg.spim.data.registration.ViewRegistration;
import mpicbg.spim.data.registration.ViewTransformAffine;
import mpicbg.spim.data.sequence.ViewId;
import net.imglib2.Interval;
import net.imglib2.realtransform.AffineTransform3D;
import net.preibisch.mvrecon.fiji.spimdata.SpimData2;
import net.preibisch.mvrecon.fiji.spimdata.explorer.FilteredAndGroupedExplorerPanel;
import net.preibisch.mvrecon.fiji.spimdata.explorer.SelectedViewDescriptionListener;
import net.preibisch.mvrecon.fiji.spimdata.explorer.popup.BDVPopup;
import net.preibisch.mvrecon.fiji.spimdata.explorer.popup.BasicBDVPopup;
import net.preibisch.mvrecon.process.boundingbox.BoundingBoxMaximal;
import net.preibisch.stitcher.algorithm.TransformTools;

public class TranslateGroupManuallyPanel extends JPanel implements SelectedViewDescriptionListener< AbstractSpimData< ? > >
{

    private static final long serialVersionUID = 1L;
    private final static AffineTransform3D identity = new AffineTransform3D();
    private final static int conversionFactor = 10;
    private final static double eps = 0.001;
    private final static int VALUE_TEXT_LEN = 6;
    private final static int MAX_HISTORY_SIZE = 20; // Maximum number of undo steps

    private final Set< ViewId > selected;
    private SpimData2 data;
    private AffineTransform3D theTransform;
    private Interval bb;
    private BasicBDVPopup bdvPopup;

    // History management for undo/redo
    private ArrayList<TransformationCheckpoint> historyStack;
    private int historyPosition; // Current position in history (-1 means no history)

    private JFrame parent;
    private JSlider xslider;
    private JSlider yslider;
    private JSlider rotationslider;
    private JPanel rotationRangeButtonPanel; // NEW: panel containing preset buttons
    private JButton[] rotationRangeButtons; // NEW: preset range buttons
    private int currentRotationRange = 180; // NEW: current selected range in degrees
    private JSlider scalingslider_x;
    private JSlider scalingslider_y;

    private JTextField  xValueTextField;
    private JTextField  yValueTextField;
    private JTextField  rotationValueTextField;
    private JTextField  scalingValueTextField_x;
    private JTextField  scalingValueTextField_y;

    private JButton undoButton;

    public TranslateGroupManuallyPanel(SpimData2 data, Collection< ? extends ViewId > selectedInitial, BasicBDVPopup bdvPopup, JFrame parent)
    {
        this.parent = parent;
        this.data = data;
        this.bdvPopup = bdvPopup;
        theTransform = new AffineTransform3D();

        // Initialize history management
        historyStack = new ArrayList<>();
        historyPosition = -1; // -1 means no history yet

        selected = new HashSet<>();
        selected.addAll( selectedInitial );

        bb = new BoundingBoxMaximal( selected, data ).estimate( "" );

        initGUI();
    }

    private void initGUI()
    {
        this.setLayout( new BoxLayout( this, BoxLayout.PAGE_AXIS ) );
        this.setBorder( BorderFactory.createEmptyBorder( 10, 20, 10, 20 ) );
        this.setBackground(Color.WHITE);
        this.setOpaque(true);

        if (bb != null)
        {
            xslider = new JSlider( - (int) bb.dimension( 0 ) * conversionFactor,  (int) bb.dimension( 0 ) * conversionFactor, 0 );
            yslider = new JSlider( - (int) bb.dimension( 1 ) * conversionFactor,  (int) bb.dimension( 1 ) * conversionFactor, 1 );
            rotationslider = new JSlider(-18000, 18000, 0);

            // NEW: Create rotation range button group
            createRotationRangeButtons();

            scalingslider_x = new JSlider(2500, 10000, 5000);
            scalingslider_y = new JSlider(2500, 10000, 5000);
        }
        else
        {
            xslider = new JSlider(-1, 1, 0);
            yslider = new JSlider(-1, 1, 0);
            rotationslider = new JSlider(-1, 1, 0);
            createRotationRangeButtons(); // disabled state
            scalingslider_x = new JSlider(0, 2, 1);
            scalingslider_y = new JSlider(0, 2, 1);
            xslider.setEnabled( false );
            yslider.setEnabled( false );
            rotationslider.setEnabled( false );
            for (JButton btn : rotationRangeButtons) {
                btn.setEnabled(false);
            }
            scalingslider_x.setEnabled( false );
            scalingslider_y.setEnabled( false );
        }
        xslider.setBackground(Color.WHITE);
        yslider.setBackground(Color.WHITE);
        rotationslider.setBackground(Color.WHITE);
        scalingslider_x.setBackground(Color.WHITE);
        scalingslider_y.setBackground(Color.WHITE);

        xslider.setPreferredSize( new Dimension( 300, 20 ) );
        yslider.setPreferredSize( new Dimension( 300, 20 ) );
        rotationslider.setPreferredSize( new Dimension( 300, 20 ) );
        scalingslider_x.setPreferredSize( new Dimension( 300, 20 ) );
        scalingslider_y.setPreferredSize( new Dimension( 300, 20 ) );

        xslider.addChangeListener( event -> slidersUpdated());
        yslider.addChangeListener( event -> slidersUpdated());
        rotationslider.addChangeListener( event -> slidersUpdated());
        scalingslider_x.addChangeListener( event -> slidersUpdated());
        scalingslider_y.addChangeListener( event -> slidersUpdated());

        xValueTextField         = createValueField("0.0");
        yValueTextField         = createValueField("0.0");
        rotationValueTextField  = createValueField("0.0");
        scalingValueTextField_x = createValueField("1.0");
        scalingValueTextField_y = createValueField("1.0");

        // Add listeners for keyboard input
        addTextFieldListeners(xValueTextField, xslider, conversionFactor);
        addTextFieldListeners(yValueTextField, yslider, conversionFactor);
        // Rotation uses dynamic scale, handle separately
        addRotationTextFieldListener();
        addTextFieldListeners(scalingValueTextField_x, scalingslider_x, 5000.0);
        addTextFieldListeners(scalingValueTextField_y, scalingslider_y, 5000.0);


        final JPanel xSliderPanel = new JPanel();
        xSliderPanel.setLayout( new BoxLayout( xSliderPanel, BoxLayout.LINE_AXIS ) );
        xSliderPanel.setBackground(Color.WHITE);
        xSliderPanel.add( new JLabel( "X: " ) );
        xSliderPanel.add( xslider );
        xSliderPanel.add( xValueTextField );

        final JPanel ySliderPanel = new JPanel();
        ySliderPanel.setLayout( new BoxLayout( ySliderPanel, BoxLayout.LINE_AXIS ) );
        ySliderPanel.setBackground(Color.WHITE);
        ySliderPanel.add( new JLabel( "Y: " ) );
        ySliderPanel.add( yslider );
        ySliderPanel.add( yValueTextField );

        final JPanel rotationSliderPanel = new JPanel();
        rotationSliderPanel.setLayout( new BoxLayout( rotationSliderPanel, BoxLayout.LINE_AXIS ) );
        rotationSliderPanel.setBackground(Color.WHITE);
        rotationSliderPanel.add( new JLabel( "Rotation: " ) );
        rotationSliderPanel.add( rotationslider );
        rotationSliderPanel.add( rotationValueTextField );

        final JPanel scalingSliderPanel_x = new JPanel();
        scalingSliderPanel_x.setLayout( new BoxLayout( scalingSliderPanel_x, BoxLayout.LINE_AXIS ) );
        scalingSliderPanel_x.setBackground(Color.WHITE);
        scalingSliderPanel_x.add( new JLabel( "Scaling X: " ) );
        scalingSliderPanel_x.add( scalingslider_x );
        scalingSliderPanel_x.add( scalingValueTextField_x );

        final JPanel scalingSliderPanel_y = new JPanel();
        scalingSliderPanel_y.setLayout( new BoxLayout( scalingSliderPanel_y, BoxLayout.LINE_AXIS ) );
        scalingSliderPanel_y.setBackground(Color.WHITE);
        scalingSliderPanel_y.add( new JLabel( "Scaling Y: " ) );
        scalingSliderPanel_y.add( scalingslider_y );
        scalingSliderPanel_y.add( scalingValueTextField_y );

        // ============ Layout: Translation Section ============
        this.add( xSliderPanel );
        this.add( Box.createVerticalStrut(10) );
        this.add( ySliderPanel );
        this.add( Box.createVerticalStrut(15) ); // Extra space before rotation section

        // ============ Layout: Rotation Section ============
        // Add a visual separator line
        JSeparator separator1 = new JSeparator(JSeparator.HORIZONTAL);
        separator1.setMaximumSize(new Dimension(Integer.MAX_VALUE, 1));
        separator1.setForeground(new Color(200, 200, 200));
        this.add( separator1 );
        this.add( Box.createVerticalStrut(20) );

        // Rotation range buttons
        this.add( rotationRangeButtonPanel );
//        this.add( Box.createVerticalStrut(5) );

        // Rotation slider
        this.add( rotationSliderPanel );
        this.add( Box.createVerticalStrut(20) ); // Extra space after rotation section

        // ============ Layout: Scaling Section ============
        // Add a visual separator line
        JSeparator separator2 = new JSeparator(JSeparator.HORIZONTAL);
        separator2.setMaximumSize(new Dimension(Integer.MAX_VALUE, 1));
        separator2.setForeground(new Color(200, 200, 200));
        this.add( separator2 );
        this.add( Box.createVerticalStrut(10) );

        this.add( scalingSliderPanel_x );
        this.add( Box.createVerticalStrut(10) );
        this.add( scalingSliderPanel_y );

        final JPanel footer = new JPanel();
        footer.setLayout( new BoxLayout( footer, BoxLayout.LINE_AXIS ) );
        footer.setBackground(Color.WHITE);
        footer.setBorder( BorderFactory.createEmptyBorder( 10, 0, 0, 0 ) );

        final JButton applyButton = new JButton( "Apply" );
        final JButton closeButton = new JButton( "Close" );
        undoButton = new JButton( "Undo" );

        applyButton.addActionListener( event -> applyTranslation() );
        closeButton.addActionListener( event -> quit() );
        undoButton.addActionListener( event -> undo() );

        // Initially disable undo button
        undoButton.setEnabled(false);

        footer.add( closeButton );
        footer.add( Box.createHorizontalStrut(5) );
        footer.add( undoButton );
        footer.add( Box.createHorizontalGlue() ); // Push Apply to the right
        footer.add( applyButton );

        this.add( footer );
    }
    private JTextField createValueField(String text) {
        JTextField field = new JTextField(text);
        field.setHorizontalAlignment(JTextField.RIGHT);
        field.setEditable(true);  // Changed to true to allow keyboard input
        field.setBackground(Color.WHITE);
        field.setBorder(BorderFactory.createLineBorder(new Color(220, 220, 220)));
        field.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));

        field.setPreferredSize(new Dimension(45, 26));
        field.setMaximumSize(new Dimension(45, 26));
        field.setMinimumSize(new Dimension(45, 26));

        return field;
    }

    /**
     * Add listeners to text field to update slider when user types a value
     * @param field - the text field
     * @param slider - the corresponding slider
     * @param scaleFactor - conversion factor (e.g., 10.0 for translation, 100.0 for rotation)
     */
    private void addTextFieldListeners(JTextField field, JSlider slider, double scaleFactor) {
        // ActionListener fires when user presses Enter
        field.addActionListener(e -> {
            updateSliderFromTextField(field, slider, scaleFactor);
        });

        // FocusListener fires when user tabs away or clicks elsewhere
        field.addFocusListener(new java.awt.event.FocusAdapter() {
            @Override
            public void focusLost(java.awt.event.FocusEvent e) {
                updateSliderFromTextField(field, slider, scaleFactor);
            }
        });
    }

    /**
     * Add special listener for rotation text field (uses dynamic scale)
     */
    private void addRotationTextFieldListener() {
        // ActionListener fires when user presses Enter
        rotationValueTextField.addActionListener(e -> {
            updateRotationSliderFromTextField();
        });

        // FocusListener fires when user tabs away or clicks elsewhere
        rotationValueTextField.addFocusListener(new java.awt.event.FocusAdapter() {
            @Override
            public void focusLost(java.awt.event.FocusEvent e) {
                updateRotationSliderFromTextField();
            }
        });
    }

    /**
     * Update rotation slider from text field input (uses proportional scale)
     */
    private void updateRotationSliderFromTextField() {
        try {
            String text = rotationValueTextField.getText().trim();
            double degrees = Double.parseDouble(text);

            // Convert degrees to slider units using proportional scale
            // slider_value = degrees * (18000 / currentRotationRange)
            int sliderValue = (int) Math.round(degrees * (18000.0 / currentRotationRange));

            // Clamp to slider range
            sliderValue = Math.max(rotationslider.getMinimum(), Math.min(rotationslider.getMaximum(), sliderValue));

            // Update slider
            if (rotationslider.getValue() != sliderValue) {
                rotationslider.setValue(sliderValue);
                slidersUpdated();
            } else {
                slidersUpdated();
            }
        } catch (NumberFormatException ex) {
            // Invalid input - restore field to current slider value
            double currentDegrees = rotationslider.getValue() * (currentRotationRange / 18000.0);
            int decimals = currentRotationRange <= 5 ? 4 : (currentRotationRange <= 90 ? 3 : 2);
            rotationValueTextField.setText(padLeft(String.format("%." + decimals + "f", currentDegrees), VALUE_TEXT_LEN));
        }
    }

    /**
     * Update slider value based on text field input
     * @param field - the text field
     * @param slider - the corresponding slider
     * @param scaleFactor - conversion factor
     */
    private void updateSliderFromTextField(JTextField field, JSlider slider, double scaleFactor) {
        try {
            String text = field.getText().trim();
            double value = Double.parseDouble(text);
            int sliderValue = (int) Math.round(value * scaleFactor);

            // Clamp to slider range
            sliderValue = Math.max(slider.getMinimum(), Math.min(slider.getMaximum(), sliderValue));

            // Check if value actually changed
            if (slider.getValue() != sliderValue) {
                slider.setValue(sliderValue);
                // The ChangeListener should trigger slidersUpdated(), but call it explicitly to ensure it happens
                slidersUpdated();
            } else {
                // Value didn't change, but still need to update in case this is a fresh input
                slidersUpdated();
            }
        } catch (NumberFormatException ex) {
            // Invalid input - restore field to current slider value
            field.setText(padLeft(Double.toString(slider.getValue() / scaleFactor), VALUE_TEXT_LEN));
        }
    }

    /**
     * Create rotation range button group with preset values
     */
    private void createRotationRangeButtons() {
        // Preset rotation ranges in degrees
        final int[] presets = {2, 5, 15, 45, 90, 180};

        rotationRangeButtons = new JButton[presets.length];
        rotationRangeButtonPanel = new JPanel();
        rotationRangeButtonPanel.setLayout(new FlowLayout(FlowLayout.LEFT, 5, 0));
        rotationRangeButtonPanel.setBackground(Color.WHITE);

        // Add label
        JLabel label = new JLabel("Rotation Range: ");
        rotationRangeButtonPanel.add(label);

        // Create buttons for each preset
        for (int i = 0; i < presets.length; i++) {
            final int range = presets[i];
            final int index = i;

            JButton button = new JButton("±" + range + "°");
            button.setFocusPainted(false);
            button.setBorderPainted(true);
            button.setContentAreaFilled(true);

            // Adjust width based on text length (±180° needs more space)
            int buttonWidth = range >= 100 ? 70 : 60;
            button.setPreferredSize(new Dimension(buttonWidth, 25));
            button.setMinimumSize(new Dimension(buttonWidth, 25));
            button.setMaximumSize(new Dimension(buttonWidth, 25));

            button.setOpaque(true);
            button.setBorder(BorderFactory.createLineBorder(new Color(200, 200, 200)));

            // Add click listener
            button.addActionListener(e -> {
                selectRotationRange(range, index);
            });

            rotationRangeButtons[i] = button;
            rotationRangeButtonPanel.add(button);
        }
    }

    /**
     * Handle rotation range button selection
     * @param range - the selected range in degrees
     * @param buttonIndex - index of the selected button
     */
    private void selectRotationRange(int range, int buttonIndex) {
        // Update button appearances
        for (int i = 0; i < rotationRangeButtons.length; i++) {
            if (i == buttonIndex) {
                // Selected button - blue background
                rotationRangeButtons[i].setBackground(new Color(0x007AFF));
                rotationRangeButtons[i].setForeground(Color.WHITE);
            } else {
                // Unselected buttons - white background
                rotationRangeButtons[i].setBackground(Color.WHITE);
                rotationRangeButtons[i].setForeground(Color.BLACK);
            }
        }

        // Calculate current rotation in degrees using OLD range scale
        // OLD scale: slider_value = degrees * (18000 / oldRange)
        double currentRotationDegrees = rotationslider.getValue() * (currentRotationRange / 18000.0);

        // Store new range
        currentRotationRange = range;

        // Proportional precision: precision = range / 18000
        // This means: slider_range = range * (18000 / range) = 18000 steps
        // But we scale it: slider_value = degrees * (18000 / range)
        // So for ±R°: slider goes from -(18000) to +(18000)
        // Precision = R / 18000
        int newMin = -18000;
        int newMax = 18000;

        // Update rotation slider range
        rotationslider.setMinimum(newMin);
        rotationslider.setMaximum(newMax);

        // Convert current rotation to new slider units
        // New scale: slider_value = degrees * (18000 / range)
        int newSliderValue = (int) Math.round(currentRotationDegrees * (18000.0 / range));

        // Clamp to new range
        if (newSliderValue < newMin) {
            rotationslider.setValue(newMin);
        } else if (newSliderValue > newMax) {
            rotationslider.setValue(newMax);
        } else {
            rotationslider.setValue(newSliderValue);
        }

        double precision = range / 18000.0;
        System.out.println("Rotation range changed to: ±" + range + "°");
        System.out.println("Previous rotation: " + String.format("%.4f", currentRotationDegrees) + "°");
        System.out.println("Slider precision: " + String.format("%.6f", precision) + "° per step");

        // Update the display
        slidersUpdated();
    }


    private void resetSliders()
    {
        // temporarily remove change listeners
        final ChangeListener[] changeListenersX = xslider.getChangeListeners();
        final ChangeListener[] changeListenersY = yslider.getChangeListeners();
        final ChangeListener[] changeListenersRotation = rotationslider.getChangeListeners();
        final ChangeListener[] changeListenersScaling_x = scalingslider_x.getChangeListeners();
        final ChangeListener[] changeListenersScaling_y = scalingslider_y.getChangeListeners();

        for ( ChangeListener cl : changeListenersX )
            xslider.removeChangeListener( cl );
        for ( ChangeListener cl : changeListenersY )
            yslider.removeChangeListener( cl );
        for ( ChangeListener cl : changeListenersRotation )
            rotationslider.removeChangeListener( cl );
        for ( ChangeListener cl : changeListenersScaling_x )
            scalingslider_x.removeChangeListener( cl );
        for ( ChangeListener cl : changeListenersScaling_y )
            scalingslider_y.removeChangeListener( cl );

        if (bb != null)
        {
            xslider.setMinimum( - (int) bb.dimension( 0 ) * conversionFactor );
            xslider.setMaximum(  (int) bb.dimension( 0 ) * conversionFactor );
            xslider.setValue( 0 );
            yslider.setMinimum( - (int) bb.dimension( 1 ) * conversionFactor );
            yslider.setMaximum( (int) bb.dimension( 1 ) * conversionFactor );
            yslider.setValue( 0 );
            rotationslider.setMinimum( -18000 );
            rotationslider.setMaximum( 18000 );
            rotationslider.setValue( 0 );
            scalingslider_x.setMinimum( 2500 );
            scalingslider_x.setMaximum( 10000 );
            scalingslider_x.setValue( 5000 );
            scalingslider_y.setMinimum( 2500 );
            scalingslider_y.setMaximum( 10000 );
            scalingslider_y.setValue( 5000 );
            xslider.setEnabled( true );
            yslider.setEnabled( true );
            rotationslider.setEnabled( true );
            scalingslider_x.setEnabled( true );
            scalingslider_y.setEnabled( true );
        }
        else
        {
            xslider.setMinimum( -1 );
            xslider.setMaximum( 1 );
            xslider.setValue( 0 );
            yslider.setMinimum( -1 );
            yslider.setMaximum( 1 );
            yslider.setValue( 0 );
            rotationslider.setMinimum( -1 );
            rotationslider.setMaximum( 1 );
            rotationslider.setValue( 0 );
            scalingslider_x.setMinimum( -1 );
            scalingslider_x.setMaximum( 1 );
            scalingslider_x.setValue( 0 );
            scalingslider_y.setMinimum( -1 );
            scalingslider_y.setMaximum( 1 );
            scalingslider_y.setValue( 0 );
            xslider.setEnabled( false );
            yslider.setEnabled( false );
            rotationslider.setEnabled( false );
            scalingslider_x.setEnabled( false );
            scalingslider_y.setEnabled( false );
        }

        xValueTextField.setText( padLeft( "0.0", VALUE_TEXT_LEN ) );
        yValueTextField.setText( padLeft( "0.0", VALUE_TEXT_LEN ) );
        rotationValueTextField.setText( padLeft( "0.0", VALUE_TEXT_LEN ) );
        scalingValueTextField_x.setText( padLeft( "1.0", VALUE_TEXT_LEN ) );
        scalingValueTextField_y.setText( padLeft( "1.0", VALUE_TEXT_LEN ) );

        // add listeners again
        for ( ChangeListener cl : changeListenersX )
            xslider.addChangeListener( cl );
        for ( ChangeListener cl : changeListenersY )
            yslider.addChangeListener( cl );
        for ( ChangeListener cl : changeListenersRotation )
            rotationslider.addChangeListener( cl );
        for ( ChangeListener cl : changeListenersScaling_x )
            scalingslider_x.addChangeListener( cl );
        for ( ChangeListener cl : changeListenersScaling_y )
            scalingslider_y.addChangeListener( cl );
    }

    public static String padLeft(String in, int minLength)
    {
        return Strings.repeat( " ", (int) Math.max( minLength - in.length(), 0 ) ) + in;
    }

    private void applyTranslation()
    {
        if (data == null)
        {
            resetSliders();
            return;
        }

        // Save checkpoint BEFORE applying transformation (so we can undo back to this state)
        saveCheckpoint();

        // update SpimData
        for (ViewId vid : selected)
        {
            final ViewRegistration vr = data.getViewRegistrations().getViewRegistration( vid );
            vr.preconcatenateTransform( new ViewTransformAffine( "Manual Translation", theTransform.copy() ) );
            vr.updateModel();
        }

        // reset sliders/transform (so we can apply again)
        theTransform = new AffineTransform3D();
        resetSliders();

        // reset and repaint Bdv if necessary
        if (bdvPopup.bdvRunning())
        {
            FilteredAndGroupedExplorerPanel.resetBDVManualTransformations( bdvPopup.getBDV() );
            bdvPopup.updateBDV();
        }

        // Update undo button state
        updateHistoryButtons();
    }


    private void slidersUpdated()
    {
        theTransform.set( xslider.getValue() / (double) conversionFactor, 0, 3 );
        theTransform.set( yslider.getValue() / (double) conversionFactor, 1, 3 );
        theTransform.set( 0.0, 2, 3 );  // Z translation is always 0

        // Calculate rotation in degrees using proportional scale
        // degrees = slider_value * (currentRotationRange / 18000)
        // Precision = currentRotationRange / 18000
        double rotationDegrees = rotationslider.getValue() * (currentRotationRange / 18000.0);
        double rotationRadians = Math.toRadians(rotationDegrees);

        theTransform.set( Math.cos(rotationRadians) * ((double) scalingslider_x.getValue() / 5000), 0, 0 );
        theTransform.set( -Math.sin(rotationRadians) * ((double) scalingslider_y.getValue() / 5000), 0, 1 );
        theTransform.set( Math.sin(rotationRadians) * ((double) scalingslider_x.getValue() / 5000), 1, 0 );
        theTransform.set( Math.cos(rotationRadians) * ((double) scalingslider_y.getValue() / 5000), 1, 1 );
        theTransform.set( 1.0, 2, 2 );

        xValueTextField.setText( padLeft( Double.toString( xslider.getValue() / (double) conversionFactor ), VALUE_TEXT_LEN ) );
        yValueTextField.setText( padLeft( Double.toString( yslider.getValue() / (double) conversionFactor ), VALUE_TEXT_LEN ) );

        // Display format depends on precision
        int decimals = currentRotationRange <= 5 ? 4 : (currentRotationRange <= 90 ? 3 : 2);
        rotationValueTextField.setText(padLeft( String.format("%." + decimals + "f", rotationDegrees), VALUE_TEXT_LEN ));

        scalingValueTextField_x.setText(padLeft( Double.toString( (double) scalingslider_x.getValue() / 5000), VALUE_TEXT_LEN ) );
        scalingValueTextField_y.setText(padLeft( Double.toString( (double) scalingslider_y.getValue() / 5000), VALUE_TEXT_LEN ) );

        if (!bdvPopup.bdvRunning())
            return;

        FilteredAndGroupedExplorerPanel.resetBDVManualTransformations( bdvPopup.getBDV() );

        final List< SourceState< ? > > sourceStates = bdvPopup.getBDV().getViewer().getVisibilityAndGrouping().getSources();
        final int currentTimepoint = bdvPopup.getBDV().getViewer().getState().getCurrentTimepoint();

        for (final SourceState< ? > state : sourceStates)
        {
            Integer vsId = getViewSetupIdFromBDVSource( state.getSpimSource() );
            if (vsId == null)
                continue;


            if (selected.contains( new ViewId( currentTimepoint, vsId ) ))
            {
                ((TransformedSource< ? >) state.getSpimSource()).setFixedTransform( theTransform );
            }

        }


        bdvPopup.getBDV().getViewer().requestRepaint();

    }

    /**
     * try to unwrap source to get the view setup id of wrapped and transformed SpimData view
     * @param source - BigDataViewer source
     * @return - view setup id if we can unwrap, null else
     */
    public static Integer getViewSetupIdFromBDVSource(Source<?> source)
    {
        if (TransformedSource.class.isInstance( source ))
        {
            Source< ? > wrappedSource = ((TransformedSource< ? >) source).getWrappedSource();
            if (SpimSource.class.isInstance( wrappedSource ))
            {
                return ( (SpimSource<?> ) wrappedSource).getSetupId();
            }
            else
                return null;
        }
        else
            return null;
    }

    @Override
    public void selectedViewDescriptions(List< List< BasicViewDescription< ? > > > viewDescriptions)
    {
        // @pietzscht
        // the entire code here has nothing to do with changing colors (I uncommented everything and it still changes colors)
        final HashSet<ViewId> selectedNew = new HashSet<>();
        viewDescriptions.forEach( vdl -> selectedNew.addAll( vdl ) );

        // selection is the same as before, do nothing
        if (selectedNew.containsAll( selected ) && selected.containsAll( selectedNew ))
            return;

        // query user to apply if model is not identity
        if ( !TransformTools.allAlmostEqual( theTransform.getRowPackedCopy(), identity.getRowPackedCopy(), eps ) )
            applyTranslation();

        // reset and repaint Bdv if necessary
        if ( bdvPopup.bdvRunning() )
        {
            //FilteredAndGroupedExplorerPanel.resetBDVManualTransformations( bdvPopup.getBDV() );
            //bdvPopup.getBDV().getViewer().requestRepaint();
        }

        // Clear history when selection changes
        clearHistory();

        // update selection
        selected.clear();
        selected.addAll( selectedNew );

        bb = new BoundingBoxMaximal( selected, data ).estimate( "" );

        theTransform = new AffineTransform3D();
        resetSliders();
    }

    @Override
    public void updateContent(AbstractSpimData< ? > data)
    {
        if (SpimData2.class.isInstance( data ))
            this.data = (SpimData2) data;
        else
            this.data = null;

        this.selected.clear();
    }

    @Override
    public void save()
    {
        // query user to apply if model is not identity
        if (!TransformTools.allAlmostEqual( theTransform.getRowPackedCopy(), identity.getRowPackedCopy(), eps ))
            applyTranslation();
    }

    @Override
    public void quit()
    {
        // query user to apply if model is not identity
        if ( !TransformTools.allAlmostEqual( theTransform.getRowPackedCopy(), identity.getRowPackedCopy(), eps ) )
            applyTranslation();

        // reset and repaint Bdv if necessary
        if ( bdvPopup.bdvRunning() )
        {
            FilteredAndGroupedExplorerPanel.resetBDVManualTransformations( bdvPopup.getBDV() );
            bdvPopup.getBDV().getViewer().requestRepaint();
        }

        // close parent, also removing this from panels listeners
        parent.dispatchEvent(new WindowEvent(parent, WindowEvent.WINDOW_CLOSING));
    }

    // ========== History Management Methods ==========

    /**
     * Inner class to store a checkpoint of transformations
     */
    private static class TransformationCheckpoint {
        Map<ViewId, AffineTransform3D> transformations;
        Set<ViewId> selectedViews;

        TransformationCheckpoint(Map<ViewId, AffineTransform3D> transformations, Set<ViewId> selectedViews) {
            this.transformations = new HashMap<>(transformations);
            this.selectedViews = new HashSet<>(selectedViews);
        }
    }

    /**
     * Save current state as a checkpoint before applying changes
     */
    private void saveCheckpoint() {
        if (data == null) return;

        // Create a map of current transformations for selected views
        Map<ViewId, AffineTransform3D> currentTransforms = new HashMap<>();
        for (ViewId vid : selected) {
            final ViewRegistration vr = data.getViewRegistrations().getViewRegistration(vid);
            // Get the complete current transformation
            AffineTransform3D transform = vr.getModel().copy();
            currentTransforms.put(vid, transform);
        }

        // If we're not at the end of history, remove all "future" checkpoints
        if (historyPosition < historyStack.size() - 1) {
            historyStack.subList(historyPosition + 1, historyStack.size()).clear();
        }

        // Add new checkpoint
        TransformationCheckpoint checkpoint = new TransformationCheckpoint(currentTransforms, selected);
        historyStack.add(checkpoint);
        historyPosition++;

        // Limit history size
        if (historyStack.size() > MAX_HISTORY_SIZE) {
            historyStack.remove(0);
            historyPosition--;
        }

        System.out.println("Checkpoint saved. History size: " + historyStack.size() +
                ", Position: " + historyPosition);
    }

    /**
     * Undo the last applied transformation
     */
    private void undo() {
        if (historyPosition < 0 || historyStack.isEmpty()) {
            System.out.println("Nothing to undo");
            return;
        }

        // Get the checkpoint at current position (state before the last apply)
        TransformationCheckpoint checkpoint = historyStack.get(historyPosition);

        // Restore transformations to that state
        restoreCheckpoint(checkpoint);

        // Move position back
        historyPosition--;

        System.out.println("Undo applied. New position: " + historyPosition);

        // Update button state
        updateHistoryButtons();
    }

    /**
     * Restore transformations from a checkpoint (used by undo)
     */
    private void restoreCheckpoint(TransformationCheckpoint checkpoint) {
        if (data == null) return;

        // Clear all transformations for the views in the checkpoint
        for (ViewId vid : checkpoint.selectedViews) {
            final ViewRegistration vr = data.getViewRegistrations().getViewRegistration(vid);

            // Get the saved transformation
            AffineTransform3D savedTransform = checkpoint.transformations.get(vid);

            if (savedTransform != null) {
                // Clear existing transforms and set to saved state
                vr.getTransformList().clear();
                vr.getTransformList().add(new ViewTransformAffine("Restored", savedTransform.copy()));
                vr.updateModel();
            }
        }

        // Reset sliders
        theTransform = new AffineTransform3D();
        resetSliders();

        // Update BDV if running
        if (bdvPopup.bdvRunning()) {
            FilteredAndGroupedExplorerPanel.resetBDVManualTransformations(bdvPopup.getBDV());
            bdvPopup.updateBDV();
        }
    }

    /**
     * Update the enabled state of undo button
     */
    private void updateHistoryButtons() {
        // Can undo if we have checkpoints (position >= 0)
        undoButton.setEnabled(historyPosition >= 0);
        undoButton.setText("Undo");
    }

    /**
     * Clear history when selection changes
     */
    private void clearHistory() {
        historyStack.clear();
        historyPosition = -1;
        updateHistoryButtons();
        System.out.println("History cleared");
    }
}