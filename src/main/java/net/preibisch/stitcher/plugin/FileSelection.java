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

import org.scijava.command.Command;
import org.scijava.plugin.Plugin;
import fiji.util.gui.GenericDialogPlus;
import ij.IJ;
import ij.ImagePlus;
import ij.gui.GenericDialog;
import mpicbg.spim.data.registration.ViewRegistration;
import mpicbg.spim.data.registration.ViewRegistrations;
import mpicbg.spim.data.registration.ViewTransformAffine;
import mpicbg.spim.data.sequence.*;
import net.imglib2.Dimensions;
import net.imglib2.FinalDimensions;
import net.imglib2.realtransform.AffineTransform3D;
import net.preibisch.legacy.io.IOFunctions;
import net.preibisch.mvrecon.fiji.spimdata.SpimData2;
import net.preibisch.mvrecon.fiji.spimdata.XmlIoSpimData2;
import net.preibisch.mvrecon.fiji.spimdata.boundingbox.BoundingBoxes;
import net.preibisch.mvrecon.fiji.spimdata.imgloaders.filemap2.FileMapEntry;
import net.preibisch.mvrecon.fiji.spimdata.imgloaders.filemap2.FileMapImgLoaderLOCI2;
import net.preibisch.mvrecon.fiji.spimdata.intensityadjust.IntensityAdjustments;
import net.preibisch.mvrecon.fiji.spimdata.interestpoints.ViewInterestPoints;
import net.preibisch.mvrecon.fiji.spimdata.pointspreadfunctions.PointSpreadFunctions;
import net.preibisch.mvrecon.fiji.spimdata.stitchingresults.StitchingResults;

import java.awt.*;
import java.io.File;
import java.util.*;
import java.util.List;
import java.util.stream.Collectors;

@Plugin(
        type = Command.class,
        menuPath = "Plugins>Test_Stitching>File Selection"
)

public class FileSelection implements Command {

    // Supported image formats
    private static final String[] IMAGE_EXTENSIONS = {
            ".tif", ".tiff", ".png", ".jpg", ".jpeg", ".bmp"
    };
    public static double stepX = 0;

    // Command line configuration (null = use GUI)
    private DatasetConfig cmdLineConfig = null;
    private String cmdLineFolderPath = null;

    @Override
    public void run() {
        IOFunctions.printIJLog = true;
        createDataset();
    }

    /**
     * Parse command line arguments
     * Usage: --folder <path> [--gridX <n>] [--gridY <n>] [--overlap <percent>] [--pixelSize <x,y,z>] [--name <dataset_name>]
     */
    public void parseArgs(String[] args) {
        cmdLineConfig = new DatasetConfig();
        // Set defaults
        cmdLineConfig.datasetName = "my_dataset";
        cmdLineConfig.gridX = -1;  // -1 means auto (number of images)
        cmdLineConfig.gridY = 1;
        cmdLineConfig.overlapPercent = 10.0;
        cmdLineConfig.pixelSizeX = 1.0;
        cmdLineConfig.pixelSizeY = 1.0;
        cmdLineConfig.pixelSizeZ = 1.0;

        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--folder":
                case "-f":
                    if (i + 1 < args.length) cmdLineFolderPath = args[++i];
                    break;
                case "--gridX":
                case "-x":
                    if (i + 1 < args.length) cmdLineConfig.gridX = Integer.parseInt(args[++i]);
                    break;
                case "--gridY":
                case "-y":
                    if (i + 1 < args.length) cmdLineConfig.gridY = Integer.parseInt(args[++i]);
                    break;
                case "--overlap":
                case "-o":
                    if (i + 1 < args.length) cmdLineConfig.overlapPercent = Double.parseDouble(args[++i]);
                    break;
                case "--pixelSize":
                case "-p":
                    if (i + 1 < args.length) {
                        String[] sizes = args[++i].split(",");
                        if (sizes.length >= 1) cmdLineConfig.pixelSizeX = Double.parseDouble(sizes[0]);
                        if (sizes.length >= 2) cmdLineConfig.pixelSizeY = Double.parseDouble(sizes[1]);
                        if (sizes.length >= 3) cmdLineConfig.pixelSizeZ = Double.parseDouble(sizes[2]);
                    }
                    break;
                case "--name":
                case "-n":
                    if (i + 1 < args.length) cmdLineConfig.datasetName = args[++i];
                    break;
                case "--help":
                case "-h":
                    printUsage();
                    System.exit(0);
                    break;
            }
        }

        if (cmdLineFolderPath == null) {
            cmdLineConfig = null;  // No folder specified, fall back to GUI
        }
    }

    private void printUsage() {
        System.out.println("Usage: FileSelection [options]");
        System.out.println("Options:");
        System.out.println("  --folder, -f <path>      Image folder path (required for CLI mode)");
        System.out.println("  --gridX, -x <n>          Grid columns (default: number of images)");
        System.out.println("  --gridY, -y <n>          Grid rows (default: 1)");
        System.out.println("  --overlap, -o <percent>  Overlap percentage (default: 10)");
        System.out.println("  --pixelSize, -p <x,y,z>  Pixel size in µm (default: 1,1,1)");
        System.out.println("  --name, -n <name>        Dataset name (default: my_dataset)");
        System.out.println("  --help, -h               Show this help message");
        System.out.println();
        System.out.println("Example:");
        System.out.println("  mvn exec:java -Dexec.mainClass=\"net.preibisch.stitcher.plugin.FileSelection\" \\");
        System.out.println("    -Dexec.args=\"--folder /path/to/images --gridX 5 --gridY 3 --overlap 15\"");
    }

    public SpimData2 createDataset() {

        // Step 1: Get folder path (CLI or GUI)
        String folderPath = cmdLineFolderPath;
        if (folderPath == null) {
            folderPath = selectFolder();
            if (folderPath == null) {
                IOFunctions.println("No folder selected. Exiting.");
                return null;
            }
        } else {
            IOFunctions.println("Using folder from command line: " + folderPath);
        }

        // Step 2: Read and sort images from folder
        List<File> imageFiles = readAndSortImages(folderPath);
        if (imageFiles.isEmpty()) {
            IOFunctions.println("No valid images found in folder: " + folderPath);
            showErrorDialog("No images found in the selected folder!");
            return null;
        }

        IOFunctions.println("Found " + imageFiles.size() + " images:");
        for (File f : imageFiles) {
            IOFunctions.println("  - " + f.getName());
        }

        // Step 3: Get dataset configuration (CLI or GUI)
        DatasetConfig config;
        if (cmdLineConfig != null) {
            config = cmdLineConfig;
            // Auto-set gridX if not specified
            if (config.gridX <= 0) {
                config.gridX = imageFiles.size();
            }
            IOFunctions.println("Using command line configuration:");
            IOFunctions.println("  Grid: " + config.gridX + " x " + config.gridY);
            IOFunctions.println("  Overlap: " + config.overlapPercent + "%");
            IOFunctions.println("  Pixel size: " + config.pixelSizeX + ", " + config.pixelSizeY + ", " + config.pixelSizeZ + " µm");
        } else {
            config = showConfigurationDialog(imageFiles.size());
            if (config == null) {
                IOFunctions.println("User canceled configuration.");
                return null;
            }
        }

        // Step 4: Create SpimData2 structure
        SpimData2 data = createSpimDataFromImages(imageFiles, config, folderPath);
        if (data == null) {
            IOFunctions.println("Failed to create dataset.");
            return null;
        }

        // Step 5: Save XML file
        String xmlPath = saveXML(data, folderPath, config.datasetName);
        if (xmlPath != null) {
            IOFunctions.println("Dataset created successfully!");
            IOFunctions.println("XML saved to: " + xmlPath);
//            showSuccessDialog("Dataset created successfully!\n\nXML file: " + xmlPath);

            Pipeline stitcher = new Pipeline();
            stitcher.setDataset(data, new File(xmlPath).toURI());
            stitcher.run();
        }

        return data;
    }

    /**
     * Step 1: Show folder selection dialog
     */
    private String selectFolder() {
        GenericDialogPlus gd = new GenericDialogPlus("Select Image Folder");

        // Add info message
        gd.addMessage("Select folder containing your images",
                new Font(Font.SANS_SERIF, Font.BOLD, 14));
        gd.addMessage("Supported formats: TIF, PNG, JPG, BMP");

        // Add directory field with browse button
        gd.addDirectoryField("Folder:", System.getProperty("user.home"), 50);

        gd.showDialog();

        if (gd.wasCanceled()) {
            return null;
        }

        return gd.getNextString();
    }

    /**
     * Step 2: Read images from folder and sort by name
     */
    private List<File> readAndSortImages(String folderPath) {
        File folder = new File(folderPath);

        if (!folder.exists() || !folder.isDirectory()) {
            IOFunctions.println("Invalid folder: " + folderPath);
            return new ArrayList<>();
        }

        // Get all files in folder
        File[] allFiles = folder.listFiles();
        if (allFiles == null) {
            return new ArrayList<>();
        }

        // Filter for image files
        List<File> imageFiles = Arrays.stream(allFiles)
                .filter(f -> isImageFile(f.getName()))
                .collect(Collectors.toList());

        // Sort by filename (natural ordering)
        Collections.sort(imageFiles, new NaturalOrderComparator());

        return imageFiles;
    }

    /**
     * Check if file is a supported image format
     */
    private boolean isImageFile(String filename) {
        String lower = filename.toLowerCase();
        for (String ext : IMAGE_EXTENSIONS) {
            if (lower.endsWith(ext)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Step 3: Show configuration dialog
     */
    private DatasetConfig showConfigurationDialog(int numImages) {
        GenericDialog gd = new GenericDialog("Dataset Configuration");

        // Dataset name
        gd.addStringField("Dataset name:", "my_dataset", 30);

        // Tile arrangement
        gd.addMessage("Tile Arrangement:", new Font(Font.SANS_SERIF, Font.BOLD, 12));
        gd.addNumericField("Grid columns (X):", numImages, 0);
        gd.addNumericField("Grid rows (Y):", 1, 0);

        // Overlap
        gd.addMessage("Overlap:", new Font(Font.SANS_SERIF, Font.BOLD, 12));
        gd.addNumericField("Overlap percentage:", 10, 0);

        // Pixel size (calibration)
        gd.addMessage("Pixel Calibration:", new Font(Font.SANS_SERIF, Font.BOLD, 12));
        gd.addNumericField("Pixel size X (µm):", 1.0, 3);
        gd.addNumericField("Pixel size Y (µm):", 1.0, 3);
        gd.addNumericField("Pixel size Z (µm):", 1.0, 3);

        gd.showDialog();

        if (gd.wasCanceled()) {
            return null;
        }

        DatasetConfig config = new DatasetConfig();
        config.datasetName = gd.getNextString();
        config.gridX = (int) gd.getNextNumber();
        config.gridY = (int) gd.getNextNumber();
        config.overlapPercent = gd.getNextNumber();
        config.pixelSizeX = gd.getNextNumber();
        config.pixelSizeY = gd.getNextNumber();
        config.pixelSizeZ = gd.getNextNumber();

        return config;
    }

    /**
     * Step 4: Create SpimData2 from image files
     */
    /**
     * Step 4: Create SpimData2 from image files
     */
    private SpimData2 createSpimDataFromImages(
            List<File> imageFiles,
            DatasetConfig config,
            String basePath) {

        // Just verify first image can be opened
        ImagePlus testImp = IJ.openImage(imageFiles.get(0).getAbsolutePath());
        if (testImp == null) {
            IOFunctions.println("Failed to open first image: " + imageFiles.get(0).getName());
            return null;
        }

        // Get first image dimensions for initial grid calculation
        int firstWidth = testImp.getWidth();
        int firstHeight = testImp.getHeight();
        testImp.close();

        IOFunctions.println("First image dimensions: " + firstWidth + " x " + firstHeight);
        IOFunctions.println("Reading individual tile dimensions...");

        // Create entities
        TimePoint tp = new TimePoint(0);
        ArrayList<TimePoint> timepoints = new ArrayList<>();
        timepoints.add(tp);

        Channel channel = new Channel(0);
        ArrayList<Channel> channels = new ArrayList<>();
        channels.add(channel);

        Angle angle = new Angle(0);
        ArrayList<Angle> angles = new ArrayList<>();
        angles.add(angle);

        Illumination illum = new Illumination(0);
        ArrayList<Illumination> illums = new ArrayList<>();
        illums.add(illum);

        // Create tiles
        ArrayList<Tile> tiles = new ArrayList<>();
        for (int i = 0; i < imageFiles.size(); i++) {
            tiles.add(new Tile(i));
        }

        // Create TimePoints object
        final TimePoints timepointsObj = new TimePoints(timepoints);

        // Create ViewSetups - read each image's dimensions individually
        final HashMap<Integer, ViewSetup> viewSetups = new HashMap<>();
        int setupId = 0;
        int tileIndex = 0;

        for (Tile tile : tiles) {
            // Read THIS image's actual dimensions
            ImagePlus imp = IJ.openImage(imageFiles.get(tileIndex).getAbsolutePath());
            if (imp == null) {
                IOFunctions.println("Warning: Failed to open image " + imageFiles.get(tileIndex).getName());
                tileIndex++;
                continue;
            }

            int width = imp.getWidth();
            int height = imp.getHeight();
            int depth = imp.getNSlices();
            imp.close(); // Close to free memory

            IOFunctions.println("Tile " + tile.getId() + " dimensions: " + width + " x " + height + " x " + depth);

            Dimensions dims = new FinalDimensions(width, height, depth);
            VoxelDimensions voxelSize = new FinalVoxelDimensions(
                    "µm",
                    config.pixelSizeX,
                    config.pixelSizeY,
                    config.pixelSizeZ
            );

            ViewSetup setup = new ViewSetup(
                    setupId++,
                    "Tile_" + tile.getId(),
                    dims,
                    voxelSize,
                    tile,
                    channel,
                    angle,
                    illum
            );

            viewSetups.put(setup.getId(), setup);
            tileIndex++;
        }


        final ArrayList<ViewId> missing = new ArrayList<>();
        final MissingViews missingViews = new MissingViews(missing);

        // Create ViewDescriptions
        SequenceDescription sequenceDescription = new SequenceDescription(
                timepointsObj,
                viewSetups,
                null,
                missingViews
        );

        // Create file map for ImgLoader
        Map<ViewId, FileMapEntry> fileMap = new HashMap<>();
        setupId = 0;
        for (File imageFile : imageFiles) {
            ViewId viewId = new ViewId(0, setupId++);

            // CORRECTED: FileMapEntry(File file, int series, int channel)
            FileMapEntry entry = new FileMapEntry(
                    imageFile,        // The actual File object
                    0,               // series index
                    0                // channel index
            );

            fileMap.put(viewId, entry);
        }

        // Create ImgLoader
        FileMapImgLoaderLOCI2 imgLoader = new FileMapImgLoaderLOCI2(
                fileMap,
                sequenceDescription,
                false
        );

        sequenceDescription.setImgLoader(imgLoader);

        // Create ViewRegistrations with grid positions
        // Use first image dimensions for initial grid (will be refined by stitching)
        ViewRegistrations viewRegistrations = new ViewRegistrations(
                createGridRegistrations(
                        sequenceDescription,
                        config,
                        firstWidth,
                        firstHeight
                )
        );

        File baseDir = new File(basePath);
        SpimData2 data = new SpimData2(
                baseDir.toURI(),
                sequenceDescription,
                viewRegistrations,
                new ViewInterestPoints(),
                new BoundingBoxes(),
                new PointSpreadFunctions(),
                new StitchingResults(),
                new IntensityAdjustments()
        );

        return data;
    }
    /**
     * Create grid-based registrations for tiles
     */
    private Map<ViewId, ViewRegistration> createGridRegistrations(
            SequenceDescription sd,
            DatasetConfig config,
            int tileWidth,
            int tileHeight) {

        Map<ViewId, ViewRegistration> registrations = new HashMap<>();

        // Calculate step size based on overlap
        stepX = tileWidth * (1.0 - config.overlapPercent / 100.0);
        double stepY = tileHeight * (1.0 - config.overlapPercent / 100.0);

        IOFunctions.println("Grid step size: " + stepX + " x " + stepY);

        int tileIdx = 0;
        for (ViewSetup setup : sd.getViewSetupsOrdered()) {
            // Calculate grid position
            int x = tileIdx % config.gridX;
            int y = tileIdx / config.gridX;

            double posX = x * stepX;
            double posY = y * stepY;

            IOFunctions.println("stepX:" + stepX);
            IOFunctions.println("stepY:" + stepY);

            IOFunctions.println("=== Iteration " + tileIdx + " ===");
            IOFunctions.println("  Setup ID: " + setup.getId());
            IOFunctions.println("  Tile ID: " + setup.getTile().getId());
            IOFunctions.println("  Grid position: (" + x + ", " + y + ")");
            IOFunctions.println("  Physical position: (" + posX + ", " + posY + ")");

            // Create transform
            AffineTransform3D transform = new AffineTransform3D();
            transform.set(
                    1, 0, 0, posX,
                    0, 1, 0, posY,
                    0, 0, 1, 0
            );

            if (tileIdx < 2) {
                IOFunctions.println("=== Tile " + tileIdx + " ===");
                IOFunctions.println("  Grid position: (" + x + ", " + y + ")");
                IOFunctions.println("  Physical position: (" + posX + ", " + posY + ")");
                IOFunctions.println("  Transform: [" +
                        transform.get(0,3) + ", " +
                        transform.get(1,3) + ", " +
                        transform.get(2,3) + "]");
            }

            // Create registration
            ViewRegistration vr = new ViewRegistration(0, setup.getId());
            vr.preconcatenateTransform(
                    new ViewTransformAffine("Grid Position", transform)
            );
            vr.updateModel();

            registrations.put(new ViewId(0, setup.getId()), vr);

            IOFunctions.println("Tile " + tileIdx + ": position (" + posX + ", " + posY + ")");
            tileIdx++;
        }

        return registrations;
    }

    /**
     * Step 5: Save XML file
     */
    private String saveXML(SpimData2 data, String basePath, String datasetName) {
        try {
            String xmlFileName = datasetName + ".xml";
            File xmlFile = new File(basePath, xmlFileName);

            // Save using XmlIoSpimData2
            new XmlIoSpimData2().save(data, xmlFile.getAbsolutePath());

            return xmlFile.getAbsolutePath();

        } catch (Exception e) {
            IOFunctions.println("Error saving XML: " + e.getMessage());
            e.printStackTrace();
            return null;
        }
    }

    /**
     * Show success dialog
     */
    private void showSuccessDialog(String message) {
        GenericDialog gd = new GenericDialog("Success");
        gd.addMessage(message, new Font(Font.SANS_SERIF, Font.PLAIN, 12));
        gd.hideCancelButton();
        gd.showDialog();
    }

    /**
     * Show error dialog
     */
    private void showErrorDialog(String message) {
        GenericDialog gd = new GenericDialog("Error");
        gd.addMessage(message, new Font(Font.SANS_SERIF, Font.BOLD, 12));
        gd.hideCancelButton();
        gd.showDialog();
    }

    /**
     * Configuration data class
     */
    private static class DatasetConfig {
        String datasetName;
        int gridX;
        int gridY;
        double overlapPercent;
        double pixelSizeX;
        double pixelSizeY;
        double pixelSizeZ;
    }

    /**
     * Natural order comparator for sorting filenames
     * Handles numeric sequences properly (e.g., file1, file2, file10)
     */
    private static class NaturalOrderComparator implements Comparator<File> {
        @Override
        public int compare(File f1, File f2) {
            return compareNatural(f1.getName(), f2.getName());
        }

        private int compareNatural(String s1, String s2) {
            int i1 = 0, i2 = 0;

            while (i1 < s1.length() && i2 < s2.length()) {
                char c1 = s1.charAt(i1);
                char c2 = s2.charAt(i2);

                if (Character.isDigit(c1) && Character.isDigit(c2)) {
                    // Extract numbers
                    int num1Start = i1;
                    while (i1 < s1.length() && Character.isDigit(s1.charAt(i1))) {
                        i1++;
                    }

                    int num2Start = i2;
                    while (i2 < s2.length() && Character.isDigit(s2.charAt(i2))) {
                        i2++;
                    }

                    // Compare as numbers
                    long n1 = Long.parseLong(s1.substring(num1Start, i1));
                    long n2 = Long.parseLong(s2.substring(num2Start, i2));

                    if (n1 != n2) {
                        return Long.compare(n1, n2);
                    }
                } else {
                    // Compare as characters
                    if (c1 != c2) {
                        return Character.compare(c1, c2);
                    }
                    i1++;
                    i2++;
                }
            }

            return Integer.compare(s1.length(), s2.length());
        }
    }

    /**
     * Main method - supports both GUI and command line mode
     *
     * GUI mode (no args):
     *   mvn exec:java -Dexec.mainClass="net.preibisch.stitcher.plugin.FileSelection"
     *
     * CLI mode (with args):
     *   mvn exec:java -Dexec.mainClass="net.preibisch.stitcher.plugin.FileSelection" \
     *     -Dexec.args="--folder /path/to/images --gridX 5 --gridY 3 --overlap 15"
     */
    public static void main(String[] args) {
        new ij.ImageJ();
        IOFunctions.printIJLog = true;
        FileSelection creator = new FileSelection();

        // Parse command line arguments if provided
        if (args.length > 0) {
            creator.parseArgs(args);
        }

        creator.createDataset();
    }
}
