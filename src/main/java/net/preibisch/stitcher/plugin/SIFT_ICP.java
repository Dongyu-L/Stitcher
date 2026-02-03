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

import mpicbg.imagefeatures.FloatArray2DSIFT;
import mpicbg.imagefeatures.Feature;
import mpicbg.models.AffineModel2D;
import mpicbg.models.PointMatch;
import ij.ImagePlus;
import ij.process.FloatProcessor;
import mpicbg.imagefeatures.FloatArray2D;

import java.util.Vector;

public class SIFT_ICP {

    private final FloatArray2DSIFT.Param siftParam;

    public SIFT_ICP() {
        // Initialize SIFT parameters
        siftParam = new FloatArray2DSIFT.Param();
        siftParam.initialSigma   = 1.6f;
        siftParam.steps          = 3;
        siftParam.minOctaveSize  = 64;
        siftParam.maxOctaveSize  = 1024;
        siftParam.fdSize         = 4;
        siftParam.fdBins         = 8;
    }
    public static FloatArray2D toFloatArray2D(ImagePlus imp) {
        // make sure processor is float
        FloatProcessor fp = (imp.getProcessor().duplicate()).convertToFloatProcessor();

        int w = fp.getWidth();
        int h = fp.getHeight();

        float[] pix = (float[]) fp.getPixels(); // length = w*h

        // FloatArray2D stores data in row-major linear array
        FloatArray2D fa = new FloatArray2D(w, h);

        // copy pixel data
        System.arraycopy(pix, 0, fa.data, 0, pix.length);

        return fa;
    }


    public void runSIFT(ImagePlus imp1, ImagePlus imp2) {
        // Convert both images to FloatArray2D
        FloatArray2D imgA = toFloatArray2D(imp1);
        FloatArray2D imgB = toFloatArray2D(imp2);

        // Create SIFT detectors
        FloatArray2DSIFT siftA = new FloatArray2DSIFT(siftParam);
        FloatArray2DSIFT siftB = new FloatArray2DSIFT(siftParam);

        // Initialize pyramids
        siftA.init(imgA);
        siftB.init(imgB);

        // Extract SIFT features
        Vector<Feature> featsA = siftA.run();
        Vector<Feature> featsB = siftB.run();

        System.out.println("Features in A: " + featsA.size());
        System.out.println("Features in B: " + featsB.size());

        // Match features using Lowe ratio
        float rod = 0.92f;
        Vector<PointMatch> matches = FloatArray2DSIFT.createMatches(featsA, featsB, rod);
        System.out.println("Initial matches: " + matches.size());

        // Run geometric consensus (RANSAC)
        AffineModel2D model = new AffineModel2D();
        Vector<PointMatch> inliers = new Vector<>();

        boolean ok = false;
        try {
            ok = model.filterRansac(
                    matches,
                    inliers,
                    2000,    // iterations
                    25.0,    // maxEpsilon
                    0.05,    // minInlierRatio
                    7        // minNumInliers
            );
        } catch (mpicbg.models.NotEnoughDataPointsException e) {
            System.out.println("RANSAC failed: not enough data points (" + e.getMessage() + ")");
            ok = false;
        }
    }

    public static void main(String[] args) {
        String p1 = "C:\\Users\\dal752681\\Downloads\\Heart\\MAX_2.tif";
        String p2 = "C:\\Users\\dal752681\\Downloads\\Heart\\MAX_3.tif";

        ImagePlus img1 = new ImagePlus(p1);
        ImagePlus img2 = new ImagePlus(p2);

        SIFT_ICP siftIcp = new SIFT_ICP();
        siftIcp.runSIFT(img1, img2);
    }

}
