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
package net.preibisch.stitcher.plugin;

import mpicbg.spim.data.registration.ViewRegistration;
import mpicbg.spim.data.registration.ViewRegistrations;
import mpicbg.spim.data.sequence.ViewId;
import java.net.URI;
import java.util.*;
import java.util.stream.Collectors;

import org.scijava.command.Command;


import ij.ImageJ;
import ij.plugin.PlugIn;
import net.preibisch.legacy.io.IOFunctions;
import net.preibisch.mvrecon.fiji.spimdata.SpimData2;
import net.preibisch.mvrecon.fiji.spimdata.XmlIoSpimData2;
import net.preibisch.stitcher.gui.StitchingExplorer;

import mpicbg.imagefeatures.FloatArray2DSIFT;
import mpicbg.models.PointMatch;
import net.imglib2.realtransform.AffineTransform3D;

public class Pipeline implements Command, PlugIn
{

    // SIFT parameters
    private FloatArray2DSIFT.Param siftParam;
    private Vector<PointMatch> matches;
    private Map<Integer, double[]> tileMovements = new HashMap<>();
    public Pipeline() {
        // Initialize SIFT parameters
        siftParam = new FloatArray2DSIFT.Param();
        siftParam.initialSigma   = 1.5f;  //The initial Gaussian blur, Controls the scale of the smallest features detected,Higher (1.6-2.0): Detects larger, more stable features; fewer total features
        siftParam.steps          = 8;  //Number of scale samples between octaves,More scale precision; more features detected; MUCH slower
        siftParam.minOctaveSize  = 16; //Minimum image dimension (width or height) to process, Higher (64-128): Skip small features; fewer total features
        siftParam.maxOctaveSize  = 1024; //Maximum image dimension to process
        siftParam.fdSize         = 4; //Feature descriptor grid size (4x4 = 16 spatial bins)
        siftParam.fdBins         = 8;
    }

    @Override
    public void run( String arg )
    {
        run();
    }
    private SpimData2 externalData = null;
    private URI externalXML = null;

    public void setDataset(SpimData2 data, URI xml) {
        this.externalData = data;
        this.externalXML = xml;
    }
    public void run()
    {
        if (externalData == null || externalXML == null) {
            IOFunctions.println("ERROR: No dataset provided! Must run FileSelection first.");
            return;
        }

        SpimData2 data = externalData;
        URI xml = externalXML;
        XmlIoSpimData2 io = new XmlIoSpimData2();

        IOFunctions.println("\n=== Initial positions after loading XML ===");
        ViewRegistrations viewRegs = data.getViewRegistrations();
        List<ViewId> viewIds = new ArrayList<>(viewRegs.getViewRegistrations().keySet());
        Collections.sort(viewIds, (v1, v2) -> Integer.compare(v1.getViewSetupId(), v2.getViewSetupId()));

        for (ViewId vid : viewIds) {
            ViewRegistration vr = viewRegs.getViewRegistration(vid);
            AffineTransform3D transform = vr.getModel();

            double posX = transform.get(0, 3);
            double posY = transform.get(1, 3);
            double posZ = transform.get(2, 3);

            IOFunctions.println("Tile " + vid.getViewSetupId() + ": (" + posX + ", " + posY + ", " + posZ + ")");
        }
        IOFunctions.println("");

        // Get all views to process
        ArrayList<mpicbg.spim.data.sequence.ViewId> selectedViews =
                SpimData2.getAllViewIdsSorted(
                        data,
                        new ArrayList<>(data.getSequenceDescription().getViewSetupsOrdered()),
                        data.getSequenceDescription().getTimePoints().getTimePointsOrdered()
                );

        //select views
        IOFunctions.println("=== Step 1: Calculating Pairwise Shifts ===");
        net.preibisch.stitcher.algorithm.SpimDataFilteringAndGrouping<SpimData2> grouping =
                new net.preibisch.stitcher.algorithm.SpimDataFilteringAndGrouping<>(data);

        grouping.addFilters(
                selectedViews.stream()
                        .map(vid -> data.getSequenceDescription().getViewDescription(vid))
                        .collect(Collectors.toList())
        );

        // Setting stitching defaults
        grouping.addGroupingFactor(mpicbg.spim.data.sequence.Illumination.class); // Combining all the illumination and channel together as a virtual view
        grouping.addGroupingFactor(mpicbg.spim.data.sequence.Channel.class);
        grouping.addComparisonAxis(mpicbg.spim.data.sequence.Tile.class);  // setting stitching by tiles
        grouping.addApplicationAxis(mpicbg.spim.data.sequence.TimePoint.class);  //process every timepoint and angle separately
        grouping.addApplicationAxis(mpicbg.spim.data.sequence.Angle.class);

        // Phase Correlation parameters
        net.preibisch.stitcher.algorithm.PairwiseStitchingParameters params =
                new net.preibisch.stitcher.algorithm.PairwiseStitchingParameters();
        long[] downsampling = {1, 1, 1};  // No downsampling        These 3 factors mean: reduction factor in (x, y, z)

        //Calculate pairwise shifts
        boolean success = Calculate_Pairwise_Shifts.processPhaseCorrelation(
                data, grouping, params, downsampling
        );

        if (!success) {
            IOFunctions.println("ERROR: Phase Correlation failed!");
            return;
        }
        new XmlIoSpimData2().save(data, xml);
        IOFunctions.println(" Phase Correlation complete, XML saved\n");

        // STEP 3: Global Optimization
        IOFunctions.println("=== Step 2: Global Optimization ===");

        net.preibisch.mvrecon.fiji.plugin.interestpointregistration.global.GlobalOptimizationParameters globalOptParams =
                new net.preibisch.mvrecon.fiji.plugin.interestpointregistration.global.GlobalOptimizationParameters();
        java.util.ArrayList removedInconsistentPairs = new java.util.ArrayList();
        boolean optSuccess = net.preibisch.stitcher.algorithm.globalopt.GlobalOptStitcher.processGlobalOptimization(
                data,
                grouping,
                globalOptParams,
                removedInconsistentPairs,
                true
        );
        if (!optSuccess) {
            IOFunctions.println("WARNING: Global Optimization had issues");
        }
        new XmlIoSpimData2().save(data, xml);
        IOFunctions.println(" Global Optimization complete\n");
        SIFT_and_Stitch.printTilePositions(data, "After Global Optimization");


        //Step 4: SIFT
        ij.gui.GenericDialog gd = new ij.gui.GenericDialog("Continue with SIFT Refinement?");
        gd.addMessage("Global Optimization is complete.");
        gd.addMessage("Do you want to continue with SIFT refinement?");
        String[] choices = {"Continue with SIFT refinement", "Switch to manual mode"};
        gd.addChoice("Action:", choices, choices[0]);
        gd.showDialog();

        if (gd.wasCanceled()) {
            IOFunctions.println("User canceled.");
            final StitchingExplorer< SpimData2 > explorer =
                    new StitchingExplorer< >( data, xml, io );
            explorer.getFrame().toFront();
            return;
        }

        String selectedChoice = gd.getNextChoice();
        if (selectedChoice.equals("Switch to manual mode")) {
//            IOFunctions.println("User chose manual mode. Skipping SIFT refinement.");
            SIFT_and_Stitch.printTilePositions(data, "Final Positions");
            final StitchingExplorer< SpimData2 > explorer = new StitchingExplorer< >( data, xml, io );
            explorer.getFrame().toFront();
            return;
        }

        SIFT_and_Stitch.sequentialSIFTExtractionAndRefinement(data, selectedViews, xml, siftParam);
        // NEW STEP 4.5: Recalculate Pairwise Shifts After SIFT
        IOFunctions.println("\n=== Step 4: Recalculating Pairwise Shifts (After SIFT Refinement) ===");

        // Create new Phase Correlation parameters
        net.preibisch.stitcher.algorithm.PairwiseStitchingParameters paramsAfterSIFT =
                new net.preibisch.stitcher.algorithm.PairwiseStitchingParameters();
        long[] downsamplingAfterSIFT = {1, 1, 1};

        // Recalculate pairwise shifts with current (SIFT-refined) positions
        boolean successAfterSIFT = Calculate_Pairwise_Shifts.processPhaseCorrelation(
                data, grouping, paramsAfterSIFT, downsamplingAfterSIFT
        );

        if (!successAfterSIFT) {
            IOFunctions.println("ERROR: Phase Correlation after SIFT failed!");
            return;
        }
        final StitchingExplorer< SpimData2 > explorer =
                new StitchingExplorer< >( data, xml, io );

        explorer.getFrame().toFront();
    }

    public static void setupTesting()
    {
        IOFunctions.printIJLog = true;

        //new net.imagej.ImageJ();
        new ImageJ();
    }

    public static void main( String[] args )
    {
        setupTesting();
        new Pipeline().run( );
    }

}