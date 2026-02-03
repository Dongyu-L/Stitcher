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

package net.preibisch.stitcher.plugin;

import ij.ImagePlus;
import mpicbg.imagefeatures.Feature;
import mpicbg.imagefeatures.FloatArray2D;
import mpicbg.imagefeatures.FloatArray2DSIFT;
import mpicbg.models.AffineModel2D;
import mpicbg.models.PointMatch;
import mpicbg.spim.data.registration.ViewRegistration;
import mpicbg.spim.data.registration.ViewRegistrations;
import mpicbg.spim.data.registration.ViewTransform;
import mpicbg.spim.data.sequence.ViewId;
import net.imglib2.realtransform.AffineTransform3D;
import net.preibisch.legacy.io.IOFunctions;
import net.preibisch.mvrecon.fiji.spimdata.SpimData2;
import net.preibisch.mvrecon.fiji.spimdata.XmlIoSpimData2;

import java.net.URI;
import java.util.ArrayList;
import java.util.Vector;
import java.util.List;


public class SIFT_and_Stitch {
    private static class SIFTFeatureData {
        mpicbg.spim.data.sequence.Tile tile1;
        mpicbg.spim.data.sequence.Tile tile2;
        Vector<PointMatch> inliers;
        double[] initialPos1;  // tile1 position before optimization
        double[] initialPos2;  // tile2 position before optimization

        SIFTFeatureData(mpicbg.spim.data.sequence.Tile t1, mpicbg.spim.data.sequence.Tile t2,
                        Vector<PointMatch> matches, double[] pos1, double[] pos2) {
            this.tile1 = t1;
            this.tile2 = t2;
            this.inliers = matches;
            this.initialPos1 = pos1.clone();
            this.initialPos2 = pos2.clone();
        }
    }
    private static ImagePlus getImagePlusForTile(SpimData2 data,
                                                 mpicbg.spim.data.sequence.TimePoint timepoint,
                                                 mpicbg.spim.data.sequence.Tile tile) {

        // Find view with this tile and timepoint
        for (mpicbg.spim.data.sequence.ViewId viewId :
                data.getSequenceDescription().getViewDescriptions().keySet()) {

            mpicbg.spim.data.sequence.ViewDescription vd =
                    data.getSequenceDescription().getViewDescriptions().get(viewId);

            if (vd.isPresent() &&
                    vd.getTimePointId() == timepoint.getId() &&
                    vd.getViewSetup().getTile().getId() == tile.getId()) {

                try {
                    // Get the image loader from SpimData2
                    mpicbg.spim.data.sequence.ImgLoader imgLoader =
                            data.getSequenceDescription().getImgLoader();

                    // Try to load using the ImgLoader
                    if (imgLoader instanceof mpicbg.spim.data.sequence.MultiResolutionImgLoader) {
                        // For multi-resolution data
                        mpicbg.spim.data.sequence.MultiResolutionImgLoader mrImgLoader =
                                (mpicbg.spim.data.sequence.MultiResolutionImgLoader) imgLoader;

                        mpicbg.spim.data.sequence.MultiResolutionSetupImgLoader< ? > setupImgLoader =
                                mrImgLoader.getSetupImgLoader(vd.getViewSetupId());

                        // Load at lowest resolution (index 0)
                        net.imglib2.RandomAccessibleInterval<?> img =
                                setupImgLoader.getImage(timepoint.getId(), 0);

                        // Convert to ImagePlus
                        return net.imglib2.img.display.imagej.ImageJFunctions.wrap(
                                (net.imglib2.RandomAccessibleInterval)img,
                                "Tile_" + tile.getId());

                    } else {
                        // For standard ImgLoader
                        mpicbg.spim.data.sequence.SetupImgLoader<?> setupImgLoader =
                                imgLoader.getSetupImgLoader(vd.getViewSetupId());

                        net.imglib2.RandomAccessibleInterval<?> img =
                                setupImgLoader.getImage(timepoint.getId());

                        // Convert to ImagePlus
                        return net.imglib2.img.display.imagej.ImageJFunctions.wrap(
                                (net.imglib2.RandomAccessibleInterval)img,
                                "Tile_" + tile.getId());
                    }

                } catch (Exception e) {
                    IOFunctions.println("  Could not load image: " + e.getMessage());
                    e.printStackTrace();
                    return null;
                }
            }
        }

        IOFunctions.println("  Could not find view for tile " + tile.getId());
        return null;
    }
    /**
     * Get the current position of a tile from ViewRegistration
     */
    private static double[] getTilePosition(SpimData2 data,
                                            mpicbg.spim.data.sequence.Tile tile,
                                            mpicbg.spim.data.sequence.TimePoint timepoint) {

        for (mpicbg.spim.data.sequence.ViewId viewId :
                data.getSequenceDescription().getViewDescriptions().keySet()) {

            mpicbg.spim.data.sequence.ViewDescription vd =
                    data.getSequenceDescription().getViewDescriptions().get(viewId);

            if (vd.isPresent() &&
                    vd.getTimePointId() == timepoint.getId() &&
                    vd.getViewSetup().getTile().getId() == tile.getId()) {

                mpicbg.spim.data.registration.ViewRegistration vr =
                        data.getViewRegistrations().getViewRegistration(viewId);

                net.imglib2.realtransform.AffineGet transform =
                        vr.getTransformList().get(0).asAffine3D();

                return new double[] { transform.get(0, 3), transform.get(1, 3), transform.get(2, 3) };
            }
        }

        return new double[] { 0, 0, 0 };
    }

    /**
     * Get the final global affine for a given (timepoint,tile).
     * Returns the first transform in that view's transform list as AffineTransform3D.
     */
    private static AffineTransform3D getTileGlobalTransform(
            SpimData2 data,
            mpicbg.spim.data.sequence.TimePoint tp,
            mpicbg.spim.data.sequence.Tile tile)
    {
        mpicbg.spim.data.registration.ViewRegistrations viewRegs = data.getViewRegistrations();

        // Find the ViewId matching this TimePoint + Tile
        for (mpicbg.spim.data.sequence.ViewId viewId :
                data.getSequenceDescription().getViewDescriptions().keySet())
        {
            mpicbg.spim.data.sequence.ViewDescription vd =
                    data.getSequenceDescription().getViewDescriptions().get(viewId);

            if (vd.isPresent()
                    && vd.getTimePointId() == tp.getId()
                    && vd.getViewSetup().getTile().getId() == tile.getId())
            {
                mpicbg.spim.data.registration.ViewRegistration vr =
                        viewRegs.getViewRegistration(viewId);

                // CREATE A NEW AffineTransform3D and copy values
                net.imglib2.realtransform.AffineGet sourceAffine =
                        vr.getTransformList().get(0).asAffine3D();

                AffineTransform3D result = new AffineTransform3D();
                // Copy the transform matrix
                for (int row = 0; row < 3; row++) {
                    for (int col = 0; col < 4; col++) {
                        result.set(sourceAffine.get(row, col), row, col);
                    }
                }
                return result;
            }
        }

        // Fallback: identity if not found
        AffineTransform3D id = new AffineTransform3D();
        id.identity();
        return id;
    }
    /**
     * Apply a 3D affine transform to a 2D local pixel coordinate (x,y,0)
     * and return global (X,Y) in a double[2].
     */
    private static double[] applyAffineToLocalXY(AffineTransform3D affine, double x, double y)
    {
        double[] in  = new double[]{ x, y, 0.0 };
        double[] out = new double[3];
        affine.apply(in, out);  // out = affine * [x,y,0,1]

        return new double[]{ out[0], out[1] }; // just XY for distance
    }

    public static double getTilePositions(SpimData2 data){
        int numShifts = 0;
        if (data.getStitchingResults() != null &&
                data.getStitchingResults().getPairwiseResults() != null)
        {
            numShifts = data.getStitchingResults().getPairwiseResults().size();
        }
        return numShifts;
    }
    /**
     * Visualize SIFT matches by drawing them on the images
     */
    private static void visualizeSIFTMatches(
            ImagePlus imp1,
            ImagePlus imp2,
            Vector<PointMatch> matches,
            mpicbg.spim.data.sequence.Tile tile1,
            mpicbg.spim.data.sequence.Tile tile2)
    {
        // Create color versions for visualization
        ImagePlus vis1 = imp1.duplicate();
        ImagePlus vis2 = imp2.duplicate();

        // Convert to RGB if needed
        if (vis1.getType() != ImagePlus.COLOR_RGB) {
            ij.process.ImageConverter ic1 = new ij.process.ImageConverter(vis1);
            ic1.convertToRGB();
        }
        if (vis2.getType() != ImagePlus.COLOR_RGB) {
            ij.process.ImageConverter ic2 = new ij.process.ImageConverter(vis2);
            ic2.convertToRGB();
        }

        // Get processors
        ij.process.ImageProcessor ip1 = vis1.getProcessor();
        ij.process.ImageProcessor ip2 = vis2.getProcessor();

        // Draw matches
        ip1.setColor(java.awt.Color.RED);
        ip2.setColor(java.awt.Color.RED);
        ip1.setLineWidth(2);
        ip2.setLineWidth(2);

        for (int i = 0; i < matches.size(); i++) {
            PointMatch pm = matches.get(i);

            double[] p1 = pm.getP1().getL();
            double[] p2 = pm.getP2().getL();

            // Draw circles around interest points
            int x1 = (int)p1[0];
            int y1 = (int)p1[1];
            int x2 = (int)p2[0];
            int y2 = (int)p2[1];

            // Draw cross-hair markers
            ip1.drawLine(x1-5, y1, x1+5, y1);
            ip1.drawLine(x1, y1-5, x1, y1+5);
            ip1.drawOval(x1-3, y1-3, 6, 6);

            ip2.drawLine(x2-5, y2, x2+5, y2);
            ip2.drawLine(x2, y2-5, x2, y2+5);
            ip2.drawOval(x2-3, y2-3, 6, 6);
        }

        // Show the images
        vis1.setTitle("Tile " + tile1.getId() + " - SIFT Points");
        vis2.setTitle("Tile " + tile2.getId() + " - SIFT Points");
        vis1.show();
        vis2.show();

        IOFunctions.println(String.format("Visualized %d SIFT matches", matches.size()));
    }

    /**
     * Apply refined transform to a tile in the SpimData2 structure
     * (Optional - uncomment the call in analyzeSIFTCoordinatesAfterOpt if needed)
     */
    private static void applyRefinedTransformToTile(
            SpimData2 data,
            mpicbg.spim.data.sequence.TimePoint tp,
            mpicbg.spim.data.sequence.Tile tile,
            AffineTransform3D refinedTransform)
    {
        mpicbg.spim.data.registration.ViewRegistrations viewRegs = data.getViewRegistrations();

        // Find the ViewId matching this TimePoint + Tile
        for (mpicbg.spim.data.sequence.ViewId viewId :
                data.getSequenceDescription().getViewDescriptions().keySet())
        {
            mpicbg.spim.data.sequence.ViewDescription vd =
                    data.getSequenceDescription().getViewDescriptions().get(viewId);

            if (vd.isPresent()
                    && vd.getTimePointId() == tp.getId()
                    && vd.getViewSetup().getTile().getId() == tile.getId())
            {
                mpicbg.spim.data.registration.ViewRegistration vr =
                        viewRegs.getViewRegistration(viewId);

                // Update the first transform in the list
                vr.getTransformList().set(0,
                        new mpicbg.spim.data.registration.ViewTransformAffine(
                                "Refined Global Optimization", refinedTransform));
                vr.updateModel();
                break;
            }
        }
    }
    /**
     * Print current tile positions from SpimData
     */
    static void printTilePositions(SpimData2 spimData, String label) {
        IOFunctions.println("\n=== " + label + " ===");

        ViewRegistrations registrations = spimData.getViewRegistrations();

        for (ViewId viewId : spimData.getSequenceDescription().getViewDescriptions().keySet()) {
            ViewRegistration reg = registrations.getViewRegistration(viewId);
            ViewTransform transform = reg.getTransformList().get(0);

            if (transform.asAffine3D() != null) {
                AffineTransform3D affine = (AffineTransform3D) transform.asAffine3D();
                double x = affine.get(0, 3);
                double y = affine.get(1, 3);
                IOFunctions.println(String.format("  Tile %d: (%.4f, %.4f)",
                        viewId.getViewSetupId() + 1, x, y));
            }
        }
    }

    /**
     * Extract SIFT and refine ONE pair at a time
     */
    public static void sequentialSIFTExtractionAndRefinement(
            SpimData2 data,
            ArrayList<ViewId> selectedViews,
            URI xml,
            FloatArray2DSIFT.Param siftParam)
    {
        try {
            java.util.List<mpicbg.spim.data.sequence.Tile> tiles =
                    data.getSequenceDescription().getAllTilesOrdered();

            if (tiles.size() < 2) {
                IOFunctions.println("Not enough tiles for SIFT extraction");
                return;
            }

            mpicbg.spim.data.sequence.TimePoint firstTP =
                    data.getSequenceDescription().getTimePoints().getTimePointsOrdered().get(0);

            // Process each consecutive pair ONE AT A TIME
            for (int pairIdx = 0; pairIdx < tiles.size() - 1; pairIdx++)
            {
                mpicbg.spim.data.sequence.Tile tileA = tiles.get(pairIdx);
                mpicbg.spim.data.sequence.Tile tileB = tiles.get(pairIdx + 1);

                IOFunctions.println(String.format("\n--- Processing Pair %d/%d: Tile %d -> Tile %d ---",
                        pairIdx + 1, tiles.size() - 1, tileA.getId(), tileB.getId()));

                // STEP 1: Extract SIFT NOW (with current positions)
                printTilePositions(data, "Before SIFT Extraction for Pair " + pairIdx);
                SIFTFeatureData siftData = extractSIFTForSinglePair(data, firstTP, tileA, tileB, siftParam);

                if (siftData == null || siftData.inliers.size() < 7) {
                    IOFunctions.println("  WARNING: Insufficient matches for this pair, skipping");
                    continue;
                }

                printMatchCoordinates(data, firstTP, tileA, tileB, siftData.inliers, pairIdx,
                        "Match Coordinates BEFORE Refinement - Pair " + pairIdx, xml);

            }

        } catch (Exception e) {
            IOFunctions.println("ERROR in sequential refinement: " + e.getMessage());
            e.printStackTrace();
        }
    }

    /**
     * Extract SIFT features for a SINGLE pair (NEW METHOD)
     */
    private static SIFTFeatureData extractSIFTForSinglePair(
            SpimData2 data,
            mpicbg.spim.data.sequence.TimePoint firstTP,
            mpicbg.spim.data.sequence.Tile tile1,
            mpicbg.spim.data.sequence.Tile tile2,
            FloatArray2DSIFT.Param siftParam)
    {
        try {
            AffineTransform3D affineA = getTileGlobalTransform(data, firstTP, tile1);
            AffineTransform3D affineB = getTileGlobalTransform(data, firstTP, tile2);
            // Get current positions (IMPORTANT: these are now up-to-date!)
            double[] pos1 = getTilePosition(data, tile1, firstTP);
            double[] pos2 = getTilePosition(data, tile2, firstTP);

            IOFunctions.println(String.format("  Current positions: Tile %d=(%.2f, %.2f), Tile %d=(%.2f, %.2f)",
                    tile1.getId(), pos1[0], pos1[1], tile2.getId(), pos2[0], pos2[1]));

            // Load images
            ImagePlus imp1 = getImagePlusForTile(data, firstTP, tile1);
            ImagePlus imp2 = getImagePlusForTile(data, firstTP, tile2);

            if (imp1 == null || imp2 == null) {
                IOFunctions.println("  WARNING: Could not load images for this pair");
                return null;
            }

            // Convert to FloatArray2D
            FloatArray2D imgA = SIFT_ICP.toFloatArray2D(imp1);
            FloatArray2D imgB = SIFT_ICP.toFloatArray2D(imp2);

            // Create SIFT detectors
            FloatArray2DSIFT siftA = new FloatArray2DSIFT(siftParam);
            FloatArray2DSIFT siftB = new FloatArray2DSIFT(siftParam);

            // Extract features
            siftA.init(imgA);
            siftB.init(imgB);
            Vector<Feature> featsA = siftA.run();
            Vector<Feature> featsB = siftB.run();

            IOFunctions.println(String.format("  Features extracted: Tile %d=%d, Tile %d=%d",
                    tile1.getId(), featsA.size(), tile2.getId(), featsB.size()));

            // Match features
            float rod = 0.92f;
            Vector<PointMatch> localMatches = FloatArray2DSIFT.createMatches(featsA, featsB, rod);
            IOFunctions.println("  Initial matches: " + localMatches.size());

            // Run RANSAC
            AffineModel2D model = new AffineModel2D();
            Vector<PointMatch> inliers  = new Vector<>();

            /*
                - 10000 iterations: Try 10,000 different random subsets to find the best model
                - 20 pixels: A match is an "inlier" if its error is < 20 pixels after transformation
                - 0.1 ratio: At least 10% of matches must be inliers for success
                - 7 minimum: Need at least 7 inliers to consider the result valid
             */
            boolean ok = model.filterRansac(localMatches, inliers , 900, 3, 0.1, 7);  // filter matches get inliers

            if (ok && inliers.size() >= 7) {
                IOFunctions.println(String.format("  RANSAC inliers: %d/%d", inliers.size(), localMatches.size()));
//                AffineTransform3D ransacTransform = convertAffineModel2DTo3D(model);
//                printAffineModel2D(model);
//                AffineTransform3D affineB_new = affineB.copy();
//                affineB_new.preConcatenate(ransacTransform);
//                printAffineTransform3D(affineB_new);
                visualizeSIFTMatches(imp1, imp2, inliers, tile1, tile2);
                return new SIFTFeatureData(tile1, tile2, inliers, pos1, pos2);
            } else {
                IOFunctions.println("  RANSAC failed for this pair");
                return null;
            }

        } catch (Exception e) {
            IOFunctions.println("ERROR extracting SIFT for pair: " + e.getMessage());
            e.printStackTrace();
            return null;
        }
    }
    private void printAffineTransform3D(AffineTransform3D affine) {
        // Extract rotation/scale components
        double m00 = affine.get(0, 0);
        double m01 = affine.get(0, 1);
        double m02 = affine.get(0, 2);
        double tx = affine.get(0, 3);

        double m10 = affine.get(1, 0);
        double m11 = affine.get(1, 1);
        double m12 = affine.get(1, 2);
        double ty = affine.get(1, 3);

        double m20 = affine.get(2, 0);
        double m21 = affine.get(2, 1);
        double m22 = affine.get(2, 2);
        double tz = affine.get(2, 3);

        IOFunctions.println("=== AffineTransform3D ===");
        IOFunctions.println(String.format("Rotation/Scale (2D): [%.6f, %.6f]", m00, m01));
        IOFunctions.println(String.format("                     [%.6f, %.6f]", m10, m11));
        IOFunctions.println(String.format("Translation:         [%.4f, %.4f, %.4f]", tx, ty, tz));
        IOFunctions.println(String.format("Full matrix:"));
        IOFunctions.println(String.format("  [%.6f  %.6f  %.6f  %.4f]", m00, m01, m02, tx));
        IOFunctions.println(String.format("  [%.6f  %.6f  %.6f  %.4f]", m10, m11, m12, ty));
        IOFunctions.println(String.format("  [%.6f  %.6f  %.6f  %.4f]", m20, m21, m22, tz));
        IOFunctions.println(String.format("  [%.6f  %.6f  %.6f  %.4f]\n", 0.0, 0.0, 0.0, 1.0));
    }
    private AffineTransform3D convertAffineModel2DTo3D(AffineModel2D model) {
        double[] params = new double[6];
        model.toArray(params);

        // IMPORTANT: toArray returns [m00, m10, m01, m11, tx, ty] (column-major!)
        double m00 = params[0];
        double m10 = params[1];
        double m01 = params[2];
        double m11 = params[3];
        double tx = params[4];
        double ty = params[5];

        AffineTransform3D transform3D = new AffineTransform3D();

        // Set 2D transform (row 0 and 1)
        transform3D.set(m00, 0, 0);
        transform3D.set(m01, 0, 1);
        transform3D.set(0.0, 0, 2);
        transform3D.set(tx, 0, 3);

        transform3D.set(m10, 1, 0);
        transform3D.set(m11, 1, 1);
        transform3D.set(0.0, 1, 2);
        transform3D.set(ty, 1, 3);

        // Set Z as identity (row 2)
        transform3D.set(0.0, 2, 0);
        transform3D.set(0.0, 2, 1);
        transform3D.set(1.0, 2, 2);
        transform3D.set(0.0, 2, 3);

        return transform3D;
    }
    double[] RANSAC_Matrix = new double[6];
    private void printAffineModel2D(AffineModel2D model) {
        // Get the affine matrix from the model
        double[] affineParams = new double[6];
        model.toArray(affineParams);
        model.toArray(RANSAC_Matrix);
        // affineParams layout: [m00, m10, m01, m11, tx, ty]
        // NOTE: This is in COLUMN-MAJOR order!
        double m00 = affineParams[0];
        double m10 = affineParams[1];
        double m01 = affineParams[2];
        double m11 = affineParams[3];
        double tx = affineParams[4];
        double ty = affineParams[5];

        IOFunctions.println("\n=== RANSAC AffineModel2D ===");
        IOFunctions.println(String.format("Rotation/Scale: [%.6f, %.6f]", m00, m01));
        IOFunctions.println(String.format("                [%.6f, %.6f]", m10, m11));
        IOFunctions.println(String.format("Translation:    [%.4f, %.4f]", tx, ty));
        IOFunctions.println(String.format("Full matrix:"));
        IOFunctions.println(String.format("  [%.6f  %.6f  %.4f]", m00, m01, tx));
        IOFunctions.println(String.format("  [%.6f  %.6f  %.4f]", m10, m11, ty));
        IOFunctions.println(String.format("  [%.6f  %.6f  %.4f]\n", 0.0, 0.0, 1.0));
    }
    /**
     * Print detailed coordinates of all interest point matches
     */
    private static void printMatchCoordinates(
            SpimData2 data,
            mpicbg.spim.data.sequence.TimePoint firstTP,
            mpicbg.spim.data.sequence.Tile tileA,
            mpicbg.spim.data.sequence.Tile tileB,
            Vector<PointMatch> inliers,
            int pairIdx,
            String label,
            URI xml)
    {
        IOFunctions.println("\n=== " + label + " ===");

        // Get current tile transforms
        AffineTransform3D affineA = getTileGlobalTransform(data, firstTP, tileA);
        AffineTransform3D affineB = getTileGlobalTransform(data, firstTP, tileB);

        IOFunctions.println(String.format("Tile %d position: (%.4f, %.4f)",
                tileA.getId(), affineA.get(0, 3), affineA.get(1, 3)));
        IOFunctions.println(String.format("Tile %d position: (%.4f, %.4f)",
                tileB.getId(), affineB.get(0, 3), affineB.get(1, 3)));

        IOFunctions.println("\n--- Interest Point Correspondences ---");
        IOFunctions.println(String.format("Total matches: %d", inliers.size()));

        double sumOffsetX = 0, sumOffsetY = 0;
        List<double[]> pAGlobalList = new ArrayList<>();
        List<double[]> pBGlobalList = new ArrayList<>();

        for (int i = 0; i < inliers.size(); i++) {
            PointMatch pm = inliers.get(i);

            // Local coordinates
            double[] pA_local = pm.getP1().getL();
            double[] pB_local = pm.getP2().getL();

            // Transform to global
            double[] pA_global = applyAffineToLocalXY(affineA, pA_local[0], pA_local[1]);
            double[] pB_global = applyAffineToLocalXY(affineB, pB_local[0], pB_local[1]);
            pB_global[0] = pB_global[0] + FileSelection.stepX;
            sumOffsetX += pA_global[0] - pB_global[0];
            sumOffsetY += pA_global[1] - pB_global[1];
            pAGlobalList.add(new double[]{ pA_global[0], pA_global[1] });
            pBGlobalList.add(new double[]{ pB_global[0], pB_global[1] });

            double dx = pA_global[0] - pB_global[0];
            double dy = pA_global[1] - pB_global[1];
            double dist = Math.sqrt(dx*dx + dy*dy);
            IOFunctions.println(String.format("  Match %3d: Tile %d: (%.2f, %.2f) -> (%.2f, %.2f) | Tile %d: (%.2f, %.2f) -> (%.2f, %.2f) | Dist: %.3f px",
                    i,
                    tileA.getId(), pA_local[0], pA_local[1], pA_global[0], pA_global[1],
                    tileB.getId(), pB_local[0], pB_local[1], pB_global[0], pB_global[1],
                    dist));
        }
        double avgOffsetX = sumOffsetX / inliers.size();
        double avgOffsetY = sumOffsetY / inliers.size();
        IOFunctions.println(String.format("\nAverage offset: (%.4f, %.4f) pixels", avgOffsetX, avgOffsetY));

//        All_Freedom_Matrix matrix_free = new All_Freedom_Matrix(0.5, 1000000000, 0.1, pairIdx);
//        AffineTransform3D optimizedAffineB = matrix_free.optimize(
//                affineA,
//                affineB,
//                inliers,  //interest points pairs
//                FileSelection.stepX
//        );
        AffineTransform3D optimizedAffineB = refineTileBLeastSquares(
                affineB,
                pAGlobalList,
                pBGlobalList
        );

        affineB = optimizedAffineB;
        applyRefinedTransformToTile(data, firstTP, tileB, affineB);
        new XmlIoSpimData2().save(data, xml);
        AffineTransform3D verifyAffine = getTileGlobalTransform(data, firstTP, tileB);

        if (Math.abs(verifyAffine.get(1,3) - affineB.get(1,3)) > 0.01) {
            IOFunctions.println("❌ WARNING: Save failed! Saved value differs from optimized value!");
        }
    }
    private static AffineTransform3D refineTileBLeastSquares(
            AffineTransform3D affineB,
            List<double[]> pAGlobal,
            List<double[]> pBGlobal)
    {
        int n = pAGlobal.size();
        if (n < 3) {
            IOFunctions.println("Not enough points for affine LS (need >= 3). Skipping refinement.");
            return affineB;
        }

        // Build 2N x 6 matrix M and 2N vector b
        // We solve for params = [m00, m01, tx, m10, m11, ty]^T
        double[][] M = new double[2 * n][6];
        double[] b = new double[2 * n];

        for (int i = 0; i < n; i++) {
            double xA = pAGlobal.get(i)[0];
            double yA = pAGlobal.get(i)[1];
            double xB = pBGlobal.get(i)[0];
            double yB = pBGlobal.get(i)[1];

            // Row for xA: xA = m00*xB + m01*yB + tx
            int r = i;
            M[r][0] = xB;
            M[r][1] = yB;
            M[r][2] = 1.0;
            // M[r][3], M[r][4], M[r][5] remain 0
            b[r] = xA;

            // Row for yA: yA = m10*xB + m11*yB + ty
            r = i + n;
            // M[r][0], M[r][1], M[r][2] remain 0
            M[r][3] = xB;
            M[r][4] = yB;
            M[r][5] = 1.0;
            b[r] = yA;
        }

        double[] params = solveLeastSquares6(M, b);
        double bestM00 = params[0];
        double bestM01 = params[1];
        double bestTx  = params[2];
        double bestM10 = params[3];
        double bestM11 = params[4];
        double bestTy  = params[5];

        IOFunctions.println("\n=== Optimized Transform Matrix (Least Squares) ===");
        IOFunctions.println("Full matrix:");
        IOFunctions.println(String.format("  [%.6f  %.6f  %.4f]", bestM00, bestM01, bestTx));
        IOFunctions.println(String.format("  [%.6f  %.6f  %.4f]", bestM10, bestM11, bestTy));
        IOFunctions.println(String.format("  [%.6f  %.6f  %.4f]\n", 0.0, 0.0, 1.0));

        // Rotation
        double rotationRadians = Math.atan2(bestM10, bestM00);
        double rotationDegrees = Math.toDegrees(rotationRadians);

        // Scaling
        double scaleX = Math.sqrt(bestM00 * bestM00 + bestM10 * bestM10);
        double scaleY = Math.sqrt(bestM01 * bestM01 + bestM11 * bestM11);

        // Shear
        double shear = (bestM00 * bestM01 + bestM10 * bestM11) / (scaleX * scaleY);

        IOFunctions.println(String.format("Rotation:    %.4f degrees (%.6f radians)", rotationDegrees, rotationRadians));
        IOFunctions.println(String.format("Scale X:     %.6f", scaleX));
        IOFunctions.println(String.format("Scale Y:     %.6f", scaleY));
        IOFunctions.println(String.format("Shear:       %.6f", shear));
        IOFunctions.println(String.format("Translation: (%.4f, %.4f)\n", bestTx, bestTy));

        AffineTransform3D delta = new AffineTransform3D();
        delta.set(bestM00, 0, 0);
        delta.set(bestM01, 0, 1);
        delta.set(0.0,     0, 2);
        delta.set(bestTx,  0, 3);

        delta.set(bestM10, 1, 0);
        delta.set(bestM11, 1, 1);
        delta.set(0.0,     1, 2);
        delta.set(bestTy,  1, 3);

        delta.set(0.0, 2, 0);
        delta.set(0.0, 2, 1);
        delta.set(1.0, 2, 2);
        delta.set(0.0, 2, 3);

        // New global transform for tile B: delta ∘ oldAffineB
        AffineTransform3D optimizedAffineB = affineB.copy();
        optimizedAffineB.preConcatenate(delta);

        // Optional: compute RMS for sanity
        double rms = computeRMSForAffine(optimizedAffineB, pAGlobal, pBGlobal);
        IOFunctions.println(String.format("LS RMS error: %.4f px", rms));

        return optimizedAffineB;
    }
    private static double[] solveLeastSquares6(double[][] M, double[] b) {
        int rows = M.length;
        int cols = 6;

        double[][] ATA = new double[cols][cols];
        double[] ATb   = new double[cols];

        // Build normal equations ATA * x = ATb
        for (int r = 0; r < rows; r++) {
            for (int i = 0; i < cols; i++) {
                double Mi = M[r][i];
                ATb[i] += Mi * b[r];
                for (int j = 0; j < cols; j++) {
                    ATA[i][j] += Mi * M[r][j];
                }
            }
        }

        // Solve 6x6 system by Gaussian elimination
        int n = cols;
        double[][] A = new double[n][n+1]; // augmented [ATA | ATb]
        for (int i = 0; i < n; i++) {
            System.arraycopy(ATA[i], 0, A[i], 0, n);
            A[i][n] = ATb[i];
        }

        // Forward elimination with partial pivoting
        for (int i = 0; i < n; i++) {
            // Pivot
            int pivot = i;
            double max = Math.abs(A[i][i]);
            for (int r = i+1; r < n; r++) {
                double val = Math.abs(A[r][i]);
                if (val > max) {
                    max = val;
                    pivot = r;
                }
            }
            if (max < 1e-12) {
                throw new RuntimeException("Singular matrix in least squares (pivot too small).");
            }
            if (pivot != i) {
                double[] tmp = A[i];
                A[i] = A[pivot];
                A[pivot] = tmp;
            }

            // Normalize row i
            double diag = A[i][i];
            for (int j = i; j <= n; j++) {
                A[i][j] /= diag;
            }

            // Eliminate below
            for (int r = i+1; r < n; r++) {
                double factor = A[r][i];
                if (factor == 0.0) continue;
                for (int j = i; j <= n; j++) {
                    A[r][j] -= factor * A[i][j];
                }
            }
        }

        // Back substitution
        double[] x = new double[n];
        for (int i = n-1; i >= 0; i--) {
            double sum = A[i][n];
            for (int j = i+1; j < n; j++) {
                sum -= A[i][j] * x[j];
            }
            x[i] = sum;
        }

        return x;
    }

    private static double computeRMSForAffine(
            AffineTransform3D affineB_new,
            List<double[]> pAGlobal,
            List<double[]> pBGlobal)
    {
        int n = pAGlobal.size();
        double sumSq = 0.0;

        for (int i = 0; i < n; i++) {
            double[] pA = pAGlobal.get(i);
            double[] pB = pBGlobal.get(i);

            double[] in  = new double[]{ pB[0], pB[1], 0.0 };
            double[] out = new double[3];
            affineB_new.apply(in, out);

            double dx = pA[0] - out[0];
            double dy = pA[1] - out[1];
            sumSq += dx*dx + dy*dy;
        }

        return Math.sqrt(sumSq / n);
    }
}
